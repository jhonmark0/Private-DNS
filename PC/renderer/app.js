(() => {
  const api = window.api;
  const el = (id) => document.getElementById(id);

  const state = {
    status: null,
    busy: false,
    loading: true,
    refreshing: false,
    noticeUntil: 0
  };

  const POLL_MS = 5000;

  const ui = {
    mainView: el('main-view'),
    appVersion: el('app-version'),
    settingsView: el('settings-view'),
    gear: el('settings-open'),
    winMin: el('win-min'),
    winClose: el('win-close'),
    cancel: el('settings-cancel'),
    save: el('settings-save'),
    dns1: el('dns-1'),
    dns2: el('dns-2'),
    settingsError: el('settings-error'),
    toggle: el('toggle'),
    title: el('state-title'),
    sub: el('state-sub'),
    chipNetwork: el('chip-network'),
    chipNetworkText: el('chip-network-text'),
    chipCrypto: el('chip-crypto'),
    chipCryptoText: el('chip-crypto-text'),
    factNetwork: el('fact-network'),
    factDns: el('fact-dns'),
    factCrypto: el('fact-crypto'),
    notice: el('notice'),
    updateProgress: el('update-progress'),
    updateProgressLabel: el('update-progress-label'),
    updateProgressPercent: el('update-progress-percent'),
    updateProgressBar: el('update-progress-bar'),
    updateProgressFill: el('update-progress-fill')
  };

  function isIPv4(value) {
    const parts = String(value || '').split('.');
    return parts.length === 4 && parts.every((part) => /^\d{1,3}$/.test(part) && Number(part) <= 255);
  }

  function layout() {
    if (!api) return;
    requestAnimationFrame(() => {
      const height = Math.ceil(document.body.getBoundingClientRect().height);
      if (height > 0) api.resize(height);
    });
  }

  async function renderAppVersion() {
    try {
      const version = await api.version();
      if (typeof version !== 'string' || !version.trim()) {
        throw new Error('The app version is unavailable.');
      }
      ui.appVersion.textContent = `Version ${version.trim()}`;
    } catch (error) {
      console.error('Could not read the app version:', error);
      ui.appVersion.textContent = 'Version unavailable';
    }
  }

  function showNotice(text, kind) {
    if (!text) {
      ui.notice.hidden = true;
      ui.notice.textContent = '';
      state.noticeUntil = 0;
      layout();
      return;
    }
    ui.notice.textContent = text;
    ui.notice.className = kind === 'error' ? 'notice error' : 'notice';
    ui.notice.hidden = false;
    // Status polling must not wipe a warning the user has not read yet.
    state.noticeUntil = Date.now() + (kind === 'error' ? 15000 : 9000);
    layout();
  }

  function showSettingsError(text) {
    if (!text) {
      ui.settingsError.hidden = true;
      ui.settingsError.textContent = '';
      return;
    }
    ui.settingsError.textContent = text;
    ui.settingsError.hidden = false;
  }

  function renderUpdateProgress(progress) {
    if (!progress || progress.state === 'failed') {
      ui.updateProgress.hidden = true;
      layout();
      return;
    }
    const percent = Math.max(0, Math.min(100, Math.round(Number(progress.percent) || 0)));
    const version = progress.version ? ` ${progress.version}` : '';
    ui.updateProgressLabel.textContent = progress.state === 'complete'
      ? 'Update downloaded. Restarting…'
      : `Downloading update${version}`;
    ui.updateProgressPercent.textContent = `${percent}%`;
    ui.updateProgressBar.setAttribute('aria-valuenow', String(percent));
    ui.updateProgressFill.style.width = `${percent}%`;
    ui.updateProgress.hidden = false;
    layout();
  }

  function renderStatus(status) {
    state.status = status;
    state.loading = false;
    ui.toggle.classList.remove('busy');
    ui.toggle.disabled = false;
    if (state.noticeUntil && Date.now() >= state.noticeUntil) showNotice('');

    if (!status || status.ok === false) {
      ui.toggle.setAttribute('aria-checked', 'false');
      ui.toggle.disabled = true;
      ui.title.textContent = 'Status unavailable';
      ui.sub.textContent = 'The DNS settings could not be read.';
      ui.chipNetworkText.textContent = 'No network';
      ui.chipCryptoText.textContent = 'Off';
      ui.chipCrypto.classList.remove('on');
      ui.factNetwork.textContent = 'No network';
      ui.factDns.textContent = 'Automatic';
      ui.factCrypto.textContent = 'Not in use';
      ui.factCrypto.classList.remove('on');
      showNotice((status && status.error) || 'Could not read the DNS settings.', 'error');
      return;
    }

    const active = Boolean(status.active);
    const encrypted = Boolean(status.encrypted);
    const network = status.interfaceAlias || 'No network';
    const dns = Array.isArray(status.dns) ? status.dns.filter(Boolean) : [];

    ui.toggle.setAttribute('aria-checked', active ? 'true' : 'false');
    ui.title.textContent = active ? 'Protection is on' : 'Protection is off';
    ui.sub.textContent = active
      ? `Ads and trackers are blocked on ${network}.`
      : `Turn on to block ads and trackers on ${network}.`;

    ui.chipNetworkText.textContent = network;
    ui.chipCryptoText.textContent = encrypted ? 'Encrypted' : 'Off';
    ui.chipCrypto.classList.toggle('on', encrypted);

    ui.factNetwork.textContent = network;
    ui.factDns.textContent = active
      ? (status.customDns && dns.length ? dns.join(' · ') : 'Private')
      : 'Automatic';
    ui.factCrypto.textContent = encrypted ? 'Encrypted' : 'Not in use';
    ui.factCrypto.classList.toggle('on', encrypted);

    layout();
  }

  function setBusy(turningOn) {
    state.busy = true;
    ui.toggle.disabled = true;
    ui.toggle.classList.add('busy');
    ui.toggle.setAttribute('aria-checked', turningOn ? 'true' : 'false');
    ui.title.textContent = turningOn ? 'Connecting…' : 'Turning off…';
    ui.sub.textContent = turningOn
      ? 'Applying the encrypted DNS settings.'
      : 'Restoring the previous DNS settings.';
    showNotice('');
  }

  async function refresh() {
    if (!api || state.busy || state.refreshing) return;
    state.refreshing = true;
    try {
      const status = await api.status();
      if (!state.busy) renderStatus(status);
    } catch (error) {
      if (!state.busy) renderStatus({ ok: false, error: String(error && error.message ? error.message : error) });
    } finally {
      state.refreshing = false;
    }
  }

  function shouldPoll() {
    return !state.busy && !state.loading && ui.settingsView.hidden && document.visibilityState === 'visible';
  }

  async function openSettings() {
    if (!api || state.busy || state.loading) return;
    let servers = [];
    try {
      const saved = await api.settings();
      servers = Array.isArray(saved && saved.servers) ? saved.servers : [];
    } catch {
      servers = [];
    }
    ui.dns1.value = servers[0] || '';
    ui.dns2.value = servers[1] || '';
    showSettingsError('');
    ui.mainView.hidden = true;
    ui.settingsView.hidden = false;
    layout();
    ui.dns1.focus();
  }

  async function closeSettings() {
    ui.settingsView.hidden = true;
    ui.mainView.hidden = false;
    layout();
    await refresh();
  }

  async function saveSettings() {
    const servers = [ui.dns1.value.trim(), ui.dns2.value.trim()].filter(Boolean);
    const unique = [...new Set(servers)];
    const invalid = unique.find((value) => !isIPv4(value));
    if (invalid) {
      showSettingsError(`${invalid} is not a valid IPv4 address.`);
      return;
    }

    try {
      const result = await api.saveSettings({ servers: unique });
      if (!result || result.ok === false) {
        showSettingsError((result && result.error) || 'The DNS settings could not be saved.');
        return;
      }
    } catch (error) {
      showSettingsError(String(error && error.message ? error.message : error));
      return;
    }

    const wasActive = Boolean(state.status && state.status.active);
    await closeSettings();
    if (wasActive) showNotice('Saved. Turn off, then on to use the new DNS.');
  }

  async function toggle() {
    if (!api || state.busy || state.loading) return;
    if (!state.status || state.status.ok === false) return;

    const turningOn = !state.status.active;
    setBusy(turningOn);

    let result;
    try {
      result = turningOn ? await api.apply() : await api.restore();
    } catch (error) {
      result = { ok: false, error: String(error && error.message ? error.message : error) };
    }

    state.busy = false;
    ui.toggle.classList.remove('busy');

    if (!result || result.ok === false) {
      renderStatus(result && result.status ? result.status : state.status);
      showNotice((result && result.error) || 'Windows did not change the DNS settings. Try again.', 'error');
      return;
    }

    if (result.status) {
      renderStatus(result.status);
    } else {
      await refresh();
    }

    if (Array.isArray(result.warnings) && result.warnings.length) {
      showNotice(result.warnings.join(' '));
    }
  }

  async function init() {
    if (api && typeof api.version === 'function') {
      renderAppVersion();
    } else {
      console.error('The app version API is unavailable.');
      ui.appVersion.textContent = 'Version unavailable';
    }
    if (api && api.onUpdateProgress) api.onUpdateProgress(renderUpdateProgress);
    ui.toggle.addEventListener('click', toggle);
    ui.gear.addEventListener('click', openSettings);
    ui.winMin.addEventListener('click', () => api.minimize());
    ui.winClose.addEventListener('click', () => api.close());
    ui.cancel.addEventListener('click', closeSettings);
    ui.save.addEventListener('click', saveSettings);

    document.addEventListener('keydown', (event) => {
      if (event.key === 'Escape' && !ui.settingsView.hidden) closeSettings();
      if (event.key === 'Enter' && !ui.settingsView.hidden) saveSettings();
    });

    window.addEventListener('focus', () => {
      if (!state.busy && ui.settingsView.hidden) refresh();
    });
    document.addEventListener('visibilitychange', () => {
      if (document.visibilityState === 'visible' && !state.busy && ui.settingsView.hidden) refresh();
    });

    window.setInterval(() => {
      if (shouldPoll()) refresh();
    }, POLL_MS);

    layout();
    if (document.fonts && document.fonts.ready) document.fonts.ready.then(layout);

    try {
      renderStatus(await api.status());
    } catch (error) {
      renderStatus({ ok: false, error: String(error && error.message ? error.message : error) });
    }
  }

  init();
})();
