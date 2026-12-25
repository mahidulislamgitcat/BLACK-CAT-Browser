'use strict';

const { contextBridge, ipcRenderer } = require('electron');

contextBridge.exposeInMainWorld('browserAPI', {
  getState: () => ipcRenderer.invoke('browser:get-state'),
  newTab: (options) => ipcRenderer.invoke('browser:new-tab', options),
  switchTab: (id) => ipcRenderer.invoke('browser:switch-tab', id),
  closeTab: (id) => ipcRenderer.invoke('browser:close-tab', id),
  navigate: (input) => ipcRenderer.invoke('browser:navigate', input),
  back: () => ipcRenderer.invoke('browser:back'),
  forward: () => ipcRenderer.invoke('browser:forward'),
  reload: () => ipcRenderer.invoke('browser:reload'),
  stop: () => ipcRenderer.invoke('browser:stop'),
  home: () => ipcRenderer.invoke('browser:home'),
  toggleBookmark: () => ipcRenderer.invoke('browser:bookmark-toggle'),
  setChromeHeight: (height) => ipcRenderer.invoke('browser:set-chrome-height', height),
  clearHistory: () => ipcRenderer.invoke('browser:clear-history'),
  restoreClosed: () => ipcRenderer.invoke('browser:restore-closed'),
  find: (text) => ipcRenderer.invoke('browser:find', text),
  findNext: (text) => ipcRenderer.invoke('browser:find-next', text),
  findPrevious: (text) => ipcRenderer.invoke('browser:find-previous', text),
  stopFind: () => ipcRenderer.invoke('browser:stop-find'),
  openDownload: (id, reveal) => ipcRenderer.invoke('browser:open-download', id, reveal),
  removeDownload: (id) => ipcRenderer.invoke('browser:remove-download', id),
  clearSiteData: () => ipcRenderer.invoke('browser:clear-site-data'),
  openDevTools: () => ipcRenderer.invoke('browser:open-devtools'),
  onState: (callback) => ipcRenderer.on('browser:state', (_event, state) => callback(state)),
  onFocusAddress: (callback) => ipcRenderer.on('browser:focus-address', callback),
  onShowFind: (callback) => ipcRenderer.on('browser:show-find', callback),
  onOpenPanel: (callback) => ipcRenderer.on('browser:open-panel', (_event, name) => callback(name))
});
