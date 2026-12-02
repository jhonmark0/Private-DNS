const { app, BrowserWindow, Tray, Menu, nativeImage, ipcMain, dialog } = require('electron');
const path = require('node:path');
const fs = require('node:fs');
const os = require('node:os');
const { spawn } = require('node:child_process');
const config = require('./config');
const { autoUpdater } = require('electron-updater');

const baseDir = app.isPackaged ? path.dirname(process.execPath) : __dirname;
const dataDir = path.join(baseDir, 'data');
// PowerShell cannot open a script through Electron's virtual app.asar path.
// electron-builder copies this native script to resources/scripts when packaged.
const dnsScript = app.isPackaged
  ? path.join(process.resourcesPath, 'scripts', 'dns.ps1')
  : path.join(__dirname, 'scripts', 'dns.ps1');
const backupPath = path.join(dataDir, 'backup.json');
const settingsPath = path.join(dataDir, 'settings.json');
const capturePath = process.env.PRIVATE_DNS_CAPTURE;
const captureScale = process.env.PRIVATE_DNS_SCALE || '1';
const mockSetting = process.env.PRIVATE_DNS_MOCK_STATUS;
let mockActive = mockSetting === 'active';

if (process.env.PRIVATE_DNS_SCALE) {
  app.commandLine.appendSwitch('force-device-scale-factor', captureScale);
}

function ensureDataDir() {
  try {
    fs.mkdirSync(dataDir, { recursive: true });
  } catch {
    // The elevated PowerShell script reports a write failure if the folder is read-only.
  }
}

function isIPv4(value) {
  const parts = String(value || '').split('.');
  if (parts.length !== 4) return false;
  return parts.every((part) => /^\d{1,3}$/.test(part) && Number(part) <= 255);
}

function sanitizeServers(list) {
  const input = Array.isArray(list) ? list : [];
  const seen = new Set();
  for (const item of input) {
    const value = String(item || '').trim();
    if (!value) continue;
    if (!isIPv4(value)) throw new Error(`"${value}" is not a valid IPv4 address.`);
    if (!seen.has(value)) seen.add(value);
  }
  return [...seen].slice(0, 2);
}

function readSettings() {
  try {
    const raw = JSON.parse(fs.readFileSync(settingsPath, 'utf8'));
    return { servers: sanitizeServers(raw && raw.servers) };
  } catch {
    return { servers: [] };
  }
}

function dnsSpecs() {
  const { servers } = readSettings();
  return {
    servers,
    serversSpec: servers.join(','),
    templateSpec: servers.length ? '' : config.dohTemplate
  };
}

function extractJson(output) {
  const text = String(output || '').replace(/^\uFEFF/, '').trim();
  const start = text.indexOf('{');
  const end = text.lastIndexOf('}');
  if (start === -1 || end === -1) throw new Error('No JSON result was returned.');
  return JSON.parse(text.slice(start, end + 1));
}

function runPowerShell(args, timeoutMs = 30000) {
  return new Promise((resolve) => {
    let child;
    try {
      child = spawn('powershell.exe', args, {
        windowsHide: true,
        stdio: ['ignore', 'pipe', 'pipe']
      });
    } catch (error) {
      resolve({ code: -1, out: '', err: error.message });
      return;
    }

    let out = '';
    let err = '';
    let settled = false;
    const finish = (result) => {
      if (settled) return;
      settled = true;
      clearTimeout(timer);
      resolve(result);
    };
    const timer = setTimeout(() => {
      try {
        child.kill();
      } catch {
        // ignore
      }
      finish({ code: -1, out, err: `${err}\nThe operation timed out.`.trim(), timedOut: true });
    }, timeoutMs);

    child.stdout.on('data', (chunk) => {
      out += chunk.toString();
    });
    child.stderr.on('data', (chunk) => {
      err += chunk.toString();
    });
    child.on('error', (error) => finish({ code: -1, out, err: `${err}${error.message}` }));
    child.on('close', (code) => finish({ code, out, err }));
  });
}

function mockStatus() {
  return {
    ok: true,
    active: mockActive,
    encrypted: mockActive,
    dns: mockActive ? config.dnsServers : ['127.0.0.1'],
    interfaceAlias: 'Wi-Fi 8',
    interfaceGuid: 'mock',
    isAdmin: false,
    backupExists: mockActive,
    dohTemplate: mockActive ? config.dohTemplate : '',
    timestamp: new Date().toISOString()
  };
}

async function getStatus() {
  if (mockSetting) return mockStatus();
  const { serversSpec, templateSpec } = dnsSpecs();
  const result = await runPowerShell(
    [
      '-NoProfile',
      '-NonInteractive',
      '-ExecutionPolicy',
      'Bypass',
      '-WindowStyle',
      'Hidden',
      '-File',
      dnsScript,
      '-Action',
      'status',
      '-BackupPath',
      backupPath,
      '-ServersSpec',
      serversSpec,
      '-DohTemplateSpec',
      templateSpec
    ],
    25000
  );
  try {
    return extractJson(result.out);
  } catch {
    return {
      ok: false,
      active: false,
      encrypted: false,
      dns: [],
      interfaceAlias: '',
      error: (result.err || result.out || 'Could not read the DNS settings.').trim()
    };
  }
}

async function runDnsAction(action) {
  ensureDataDir();
  const { serversSpec, templateSpec } = dnsSpecs();
  const resultPath = path.join(os.tmpdir(), `private-dns-${process.pid}-${Date.now()}.json`);
  const run = await runPowerShell(
    [
      '-NoProfile',
      '-NonInteractive',
      '-ExecutionPolicy',
      'Bypass',
      '-WindowStyle',
      'Hidden',
      '-File',
      dnsScript,
      '-Action',
      action,
      '-BackupPath',
      backupPath,
      '-ResultPath',
      resultPath,
      '-ServersSpec',
      serversSpec,
      '-DohTemplateSpec',
      templateSpec
    ],
    180000
  );

  let result = null;
  try {
    result = JSON.parse(fs.readFileSync(resultPath, 'utf8').replace(/^\uFEFF/, ''));
  } catch {
    result = null;
  }
  try {
    fs.rmSync(resultPath, { force: true });
  } catch {
    // ignore
  }

  if (result) return result;

  const message = `${run.err || ''} ${run.out || ''}`.trim();
  return {
    ok: false,
    error:
      message.split(/\r?\n/).find((line) => line.trim()) ||
      'Windows did not apply the change. Try again.'
  };
}

async function applyDns() {
  if (mockSetting) {
    await new Promise((resolve) => setTimeout(resolve, 450));
    mockActive = true;
    return { ok: true, action: 'apply', status: mockStatus(), warnings: [] };
  }
  return runDnsAction('apply');
}

async function restoreDns() {
  if (mockSetting) {
    await new Promise((resolve) => setTimeout(resolve, 450));
    mockActive = false;
    return { ok: true, action: 'restore', status: mockStatus(), warnings: [] };
  }
  return runDnsAction('restore');
}

let mainWindow = null;
let tray = null;

function setupWindowsUpdater() {
  if (capturePath || !app.isPackaged) return;
  let downloadRequested = false;
  autoUpdater.autoDownload = false;
  autoUpdater.autoInstallOnAppQuit = false;
  autoUpdater.on('error', () => {
    if (!downloadRequested) return;
    downloadRequested = false;
    dialog.showMessageBox(mainWindow, {
      type: 'error',
      title: 'Update download failed',
      message: 'Private DNS could not download the update. Try again later.',
      buttons: ['OK']
    });
  });
  autoUpdater.on('update-available', async (info) => {
    const choice = await dialog.showMessageBox(mainWindow, {
      type: 'info',
      title: 'Private DNS update available',
      message: `Version ${info.version} is ready to install.`,
      detail: 'Download and install the update now?',
      buttons: ['Update now', 'Later'],
      defaultId: 0,
      cancelId: 1,
      noLink: true
    });
    if (choice.response === 0) {
      downloadRequested = true;
      autoUpdater.downloadUpdate().catch(() => {});
    }
  });
  autoUpdater.on('update-downloaded', async (info) => {
    downloadRequested = false;
    const choice = await dialog.showMessageBox(mainWindow, {
      type: 'info',
      title: 'Update ready to install',
      message: `Version ${info.version} has been downloaded.`,
      detail: 'Restart Private DNS to finish installing the update.',
      buttons: ['Install and restart', 'Later'],
      defaultId: 0,
      cancelId: 1,
      noLink: true
    });
    if (choice.response === 0) autoUpdater.quitAndInstall(false, true);
  });
  autoUpdater.checkForUpdates();
}

function createWindow() {
  const windowOptions = {
    width: 360,
    height: 640,
    minWidth: 360,
    minHeight: 300,
    maxWidth: 360,
    maxHeight: 1000,
    resizable: false,
    show: false,
    backgroundColor: '#f5f5f7',
    title: config.appName,
    icon: path.join(__dirname, 'assets', 'icon.ico'),
    frame: false,
    webPreferences: {
      preload: path.join(__dirname, 'preload.js'),
      contextIsolation: true,
      nodeIntegration: false,
      sandbox: true
    }
  };

  mainWindow = new BrowserWindow(windowOptions);
  mainWindow.removeMenu();
  mainWindow.loadFile(path.join(__dirname, 'renderer', 'index.html'));

  mainWindow.webContents.on('will-navigate', (event, url) => {
    if (url !== mainWindow.webContents.getURL()) event.preventDefault();
  });

  mainWindow.once('ready-to-show', () => {
    if (!capturePath) mainWindow.show();
  });

  if (capturePath) {
    mainWindow.webContents.once('did-finish-load', async () => {
      mainWindow.showInactive();
      for (let attempt = 0; attempt < 60; attempt += 1) {
        const label = await mainWindow.webContents.executeJavaScript(
          "document.getElementById('state-title').textContent"
        );
        if (label && label !== 'Checking') break;
        await new Promise((resolve) => setTimeout(resolve, 500));
      }
      if (process.env.PRIVATE_DNS_CAPTURE_VIEW === 'settings') {
        await mainWindow.webContents.executeJavaScript("document.getElementById('settings-open').click()");
        await new Promise((resolve) => setTimeout(resolve, 900));
        if (process.env.PRIVATE_DNS_CAPTURE_FILL) {
          const parts = process.env.PRIVATE_DNS_CAPTURE_FILL.split(',');
          await mainWindow.webContents.executeJavaScript(
            `document.getElementById('dns-1').value = ${JSON.stringify(parts[0] || '')};` +
              `document.getElementById('dns-2').value = ${JSON.stringify(parts[1] || '')};` +
              `document.getElementById('settings-save').click();`
          );
          await new Promise((resolve) => setTimeout(resolve, 900));
        }
      }
      await new Promise((resolve) => setTimeout(resolve, 300));
      if (process.env.PRIVATE_DNS_HOVER) {
        const hoverPoint = await mainWindow.webContents.executeJavaScript(
          `(() => { const el = document.getElementById(${JSON.stringify(
            process.env.PRIVATE_DNS_HOVER
          )}); if (!el) return null; const r = el.getBoundingClientRect(); return { x: r.left + r.width / 2, y: r.top + r.height / 2 }; })()`
        );
        if (hoverPoint) {
          mainWindow.webContents.sendInputEvent({
            type: 'mouseMove',
            x: Math.round(hoverPoint.x),
            y: Math.round(hoverPoint.y)
          });
          await new Promise((resolve) => setTimeout(resolve, 400));
        }
      }
      await mainWindow.webContents.insertCSS('.switch, .switch-knob { transition: none !important; }');
      await mainWindow.webContents.executeJavaScript(
        `document.querySelectorAll('.switch[aria-checked="true"]').forEach(function (el) { el.style.background = '#34c759'; });`
      );
      await new Promise((resolve) => setTimeout(resolve, 120));
      const image = await mainWindow.webContents.capturePage();
      fs.mkdirSync(path.dirname(capturePath), { recursive: true });
      fs.writeFileSync(capturePath, image.toPNG());
      app.quit();
    });
  }

  mainWindow.on('closed', () => {
    mainWindow = null;
  });
}

function createTray() {
  let icon = nativeImage.createFromPath(path.join(__dirname, 'assets', 'tray.png'));
  if (icon.isEmpty()) icon = nativeImage.createFromPath(path.join(__dirname, 'assets', 'icon-32.png'));
  tray = new Tray(icon);
  tray.setToolTip(config.appName);

  const menu = Menu.buildFromTemplate([
    {
      label: 'Open Private DNS',
      click: () => {
        if (!mainWindow) createWindow();
        else {
          mainWindow.show();
          mainWindow.focus();
        }
      }
    },
    { type: 'separator' },
    {
      label: 'Quit',
      click: () => app.quit()
    }
  ]);

  tray.setContextMenu(menu);
  tray.on('click', () => {
    if (!mainWindow) return createWindow();
    mainWindow.isVisible() ? mainWindow.hide() : mainWindow.show();
  });
}

ipcMain.handle('dns:status', () => getStatus());
ipcMain.handle('dns:apply', () => applyDns());
ipcMain.handle('dns:restore', () => restoreDns());

ipcMain.handle('settings:get', () => readSettings());
ipcMain.handle('settings:save', (_event, payload) => {
  try {
    const servers = sanitizeServers(payload && payload.servers);
    ensureDataDir();
    fs.writeFileSync(settingsPath, JSON.stringify({ servers }, null, 2));
    return { ok: true, servers };
  } catch (error) {
    return { ok: false, error: String(error && error.message ? error.message : error) };
  }
});

ipcMain.handle('ui:resize', (_event, height) => {
  if (!mainWindow) return true;
  const target = Math.round(Number(height));
  if (!Number.isFinite(target)) return true;
  const clamped = Math.min(1000, Math.max(300, target));
  mainWindow.setBounds({ width: 360, height: clamped });
  return true;
});

ipcMain.handle('ui:minimize', () => {
  if (mainWindow) mainWindow.minimize();
  return true;
});

ipcMain.handle('ui:close', () => {
  if (mainWindow) mainWindow.close();
  return true;
});

const gotLock = app.requestSingleInstanceLock();
if (!gotLock) {
  app.quit();
} else {
  app.on('second-instance', () => {
    if (!mainWindow) return createWindow();
    if (mainWindow.isMinimized()) mainWindow.restore();
    mainWindow.show();
    mainWindow.focus();
  });

  app.whenReady().then(() => {
    app.setAppUserModelId('com.privatedns.windows');
    ensureDataDir();
    createWindow();
    if (!capturePath) createTray();
    setupWindowsUpdater();
  });

  app.on('window-all-closed', () => app.quit());
}
