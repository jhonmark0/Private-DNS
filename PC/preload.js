const { contextBridge, ipcRenderer } = require('electron');

contextBridge.exposeInMainWorld('api', {
  status: () => ipcRenderer.invoke('dns:status'),
  version: () => ipcRenderer.invoke('app:version'),
  apply: () => ipcRenderer.invoke('dns:apply'),
  restore: () => ipcRenderer.invoke('dns:restore'),
  settings: () => ipcRenderer.invoke('settings:get'),
  saveSettings: (payload) => ipcRenderer.invoke('settings:save', payload),
  resize: (height) => ipcRenderer.invoke('ui:resize', Number(height)),
  minimize: () => ipcRenderer.invoke('ui:minimize'),
  close: () => ipcRenderer.invoke('ui:close'),
  onUpdateProgress: (callback) => {
    if (typeof callback !== 'function') return () => {};
    const listener = (_event, progress) => callback(progress);
    ipcRenderer.on('update:progress', listener);
    return () => ipcRenderer.removeListener('update:progress', listener);
  }
});
