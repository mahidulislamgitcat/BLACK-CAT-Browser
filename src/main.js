'use strict';

const { app, BrowserWindow, WebContentsView, dialog, ipcMain, session, shell } = require('electron');
const fs = require('node:fs');
const path = require('node:path');
const { pathToFileURL } = require('node:url');
const { safeUrl, isSafeWebUrl } = require('./url');

const HOME_URL = 'https://www.google.com/';
const PARTITION = 'persist:black-cat';
const RENDERER_URL = pathToFileURL(path.join(__dirname, 'renderer', 'index.html')).href;
let win;
let tabs = [];
let activeId = null;
let nextId = 1;
let chromeHeight = 130;
let storeFilePath = null;
const closedTabs = [];
const history = [];
const bookmarks = [];
const downloads = [];

function activeTab() { return tabs.find((tab) => tab.id === activeId) || null; }
function loadPersistedData() {
  storeFilePath = path.join(app.getPath('userData'), 'browser-data.json');
  try {
    const saved = JSON.parse(fs.readFileSync(storeFilePath, 'utf8'));
    if (Array.isArray(saved.history)) history.push(...saved.history.slice(-1000));
    if (Array.isArray(saved.bookmarks)) bookmarks.push(...saved.bookmarks.slice(0, 1000));
    if (Array.isArray(saved.downloads)) {
      downloads.push(...saved.downloads.slice(-100).map((item) => ({
        ...item,
        state: item.state === 'progressing' || item.state === 'paused' ? 'interrupted' : item.state
      })));
    }
  } catch (error) {
    if (error.code !== 'ENOENT') console.error('Could not load browser data:', error);
  }
}
function persistData() {
  if (!storeFilePath) return;
  try {
    fs.mkdirSync(path.dirname(storeFilePath), { recursive: true });
    fs.writeFileSync(storeFilePath, JSON.stringify({
      history: history.slice(-1000),
      bookmarks: bookmarks.slice(0, 1000),
      downloads: downloads.slice(-100)
    }), { encoding: 'utf8', mode: 0o600 });
  } catch (error) {
    console.error('Could not save browser data:', error);
  }
}
// Progress and navigation events fire many times per second; writing the file
// synchronously on each one blocks the main process. Coalesce them instead.
let persistTimer = null;
function schedulePersist() {
  clearTimeout(persistTimer);
  persistTimer = setTimeout(() => { persistTimer = null; persistData(); }, 500);
}
function publicState() {
  return {
    tabs: tabs.map(({ id, title, url, loading, canGoBack, canGoForward, isBookmarked }) =>
      ({ id, title, url, loading, canGoBack, canGoForward, isBookmarked })),
    activeId, history: history.slice(-200).reverse(), bookmarks: [...bookmarks],
    downloads: [...downloads].reverse()
  };
}
function sendState() { if (win && !win.isDestroyed()) win.webContents.send('browser:state', publicState()); }
function layout() {
  if (!win || win.isDestroyed()) return;
  const tab = activeTab();
  const [width, height] = win.getContentSize();
  if (tab) tab.view.setBounds({ x: 0, y: chromeHeight, width, height: Math.max(0, height - chromeHeight) });
}
function attachEvents(tab) {
  const wc = tab.view.webContents;
  const changed = () => {
    if (wc.isDestroyed() || !tabs.includes(tab)) return;
    tab.title = wc.getTitle() || 'New tab';
    tab.url = wc.getURL() || 'about:blank';
    tab.loading = wc.isLoading();
    tab.canGoBack = wc.navigationHistory.canGoBack();
    tab.canGoForward = wc.navigationHistory.canGoForward();
    tab.isBookmarked = bookmarks.some((b) => b.url === tab.url);
    sendState();
  };
  wc.on('page-title-updated', changed);
  wc.on('did-navigate', (_event, url) => {
    tab.url = url;
    if (/^https?:/.test(url)) {
      history.push({ title: wc.getTitle() || url, url, visitedAt: Date.now() });
      if (history.length > 1000) history.shift();
      schedulePersist();
    }
    changed();
  });
  wc.on('did-navigate-in-page', changed);
  wc.on('did-start-loading', () => { tab.loading = true; sendState(); });
  wc.on('did-stop-loading', () => { tab.loading = false; changed(); });
  wc.on('page-favicon-updated', changed);
  wc.setWindowOpenHandler(({ url }) => {
    if (isSafeWebUrl(url)) createTab(url, true);
    return { action: 'deny' };
  });
  wc.on('will-navigate', (event, url) => {
    if (!/^about:blank$/i.test(url) && !isSafeWebUrl(url)) event.preventDefault();
  });
  wc.on('will-redirect', (event, url) => {
    if (!/^about:blank$/i.test(url) && !isSafeWebUrl(url)) event.preventDefault();
  });
}
function createTab(url = HOME_URL, activate = true) {
  const view = new WebContentsView({ webPreferences: {
    partition: PARTITION, contextIsolation: true, nodeIntegration: false,
    sandbox: true, javascript: true, webSecurity: true,
    allowRunningInsecureContent: false, webviewTag: false
  }});
  view.setBackgroundColor('#101116');
  const tab = { id: nextId++, view, title: 'New tab', url: 'about:blank', loading: false, canGoBack: false, canGoForward: false };
  tabs.push(tab);
  attachEvents(tab);
  if (activate) {
    const previous = activeTab();
    if (previous && win) win.contentView.removeChildView(previous.view);
    activeId = tab.id;
    if (win) win.contentView.addChildView(view);
    layout();
  }
  view.webContents.loadURL(safeUrl(url)).catch(() => {});
  sendState();
  return tab;
}
function activateTab(id) {
  const target = tabs.find((tab) => tab.id === Number(id));
  if (!target) return false;
  const previous = activeTab();
  if (previous && win) win.contentView.removeChildView(previous.view);
  activeId = target.id;
  if (win) win.contentView.addChildView(target.view);
  layout(); sendState(); return true;
}
function closeTab(id) {
  const index = tabs.findIndex((tab) => tab.id === Number(id));
  if (index < 0) return false;
  const [tab] = tabs.splice(index, 1);
  closedTabs.push({ url: tab.url, title: tab.title });
  if (closedTabs.length > 10) closedTabs.shift();
  if (win && activeId === tab.id) win.contentView.removeChildView(tab.view);
  if (!tab.view.webContents.isDestroyed()) tab.view.webContents.close();
  if (activeId === tab.id) {
    activeId = null;
    if (tabs.length) activateTab(tabs[Math.max(0, index - 1)].id);
    else createTab(HOME_URL);
  }
  sendState(); return true;
}
function isTrustedRenderer(event) {
  const frame = event.senderFrame;
  return Boolean(
    win &&
    event.sender === win.webContents &&
    frame &&
    frame === event.sender.mainFrame &&
    frame.url === RENDERER_URL
  );
}
function handle(channel, fn) {
  ipcMain.handle(channel, async (event, ...args) => {
    if (!isTrustedRenderer(event)) throw new Error('Blocked IPC request from an untrusted renderer.');
    return fn(...args);
  });
}

function createWindow() {
  win = new BrowserWindow({
    width: 1440, height: 920, minWidth: 640, minHeight: 480,
    backgroundColor: '#101116',
    title: 'Black Cat',
    webPreferences: {
      preload: path.join(__dirname, 'preload.js'),
      contextIsolation: true, nodeIntegration: false, sandbox: true,
      webSecurity: true, allowRunningInsecureContent: false, webviewTag: false
    }
  });
  win.webContents.on('will-navigate', (event, url) => {
    if (url !== RENDERER_URL) event.preventDefault();
  });
  win.webContents.setWindowOpenHandler(() => ({ action: 'deny' }));
  win.loadURL(RENDERER_URL);
  win.on('resize', layout);
  win.on('closed', () => {
    win = null;
    for (const tab of tabs) {
      if (!tab.view.webContents.isDestroyed()) tab.view.webContents.close();
    }
    tabs = [];
    activeId = null;
  });
  createTab(HOME_URL);
}

handle('browser:get-state', () => publicState());
handle('browser:new-tab', (options = {}) => { const t = createTab(options.url || HOME_URL); return t.id; });
handle('browser:switch-tab', activateTab);
handle('browser:close-tab', closeTab);
handle('browser:navigate', (input) => { const t = activeTab(); if (!t) return false; t.view.webContents.loadURL(safeUrl(input)).catch(() => {}); return true; });
handle('browser:back', () => { const t = activeTab(); if (t && t.view.webContents.navigationHistory.canGoBack()) t.view.webContents.navigationHistory.goBack(); });
handle('browser:forward', () => { const t = activeTab(); if (t && t.view.webContents.navigationHistory.canGoForward()) t.view.webContents.navigationHistory.goForward(); });
handle('browser:reload', () => { const t = activeTab(); if (t) t.view.webContents.reload(); });
handle('browser:stop', () => { const t = activeTab(); if (t) t.view.webContents.stop(); });
handle('browser:home', () => { const t = activeTab(); if (t) t.view.webContents.loadURL(HOME_URL).catch(() => {}); });
handle('browser:bookmark-toggle', () => {
  const t = activeTab(); if (!t || !/^https?:/.test(t.url)) return publicState();
  const i = bookmarks.findIndex((b) => b.url === t.url);
  if (i >= 0) bookmarks.splice(i, 1); else bookmarks.push({ title: t.title, url: t.url });
  persistData();
  sendState(); return publicState();
});
handle('browser:set-chrome-height', (height) => { chromeHeight = Math.max(90, Math.min(260, Number(height) || 142)); layout(); });
handle('browser:clear-history', () => { history.length = 0; persistData(); sendState(); return true; });
handle('browser:restore-closed', () => { const last = closedTabs.pop(); if (last) createTab(last.url); return Boolean(last); });
handle('browser:find', (text) => { const t = activeTab(); if (t) t.view.webContents.findInPage(String(text || '')); });
handle('browser:find-next', (text) => { const t = activeTab(); if (t) t.view.webContents.findInPage(String(text || ''), { findNext: true }); });
handle('browser:find-previous', (text) => { const t = activeTab(); if (t) t.view.webContents.findInPage(String(text || ''), { forward: false, findNext: true }); });
handle('browser:stop-find', () => { const t = activeTab(); if (t) t.view.webContents.stopFindInPage('clearSelection'); });
// Files that can run code when opened. Opening them requires an explicit confirmation.
const EXECUTABLE_EXTENSIONS = new Set([
  '.exe', '.msi', '.bat', '.cmd', '.com', '.scr', '.ps1', '.vbs', '.js', '.jar',
  '.app', '.pkg', '.dmg', '.sh', '.appimage', '.deb', '.rpm'
]);
handle('browser:open-download', async (id, reveal) => {
  const item = downloads.find((d) => d.id === id); if (!item || !item.path) return false;
  if (reveal) { shell.showItemInFolder(item.path); return true; }
  if (EXECUTABLE_EXTENSIONS.has(path.extname(item.path).toLowerCase())) {
    const parent = win && !win.isDestroyed() ? win : undefined;
    const { response } = await dialog.showMessageBox(parent, {
      type: 'warning',
      buttons: ['Cancel', 'Open anyway'],
      defaultId: 0,
      cancelId: 0,
      title: 'Open downloaded program?',
      message: `"${item.filename}" can run code on this computer.`,
      detail: 'Only open it if you trust the website it came from.'
    });
    if (response !== 1) return false;
  }
  await shell.openPath(item.path); return true;
});
handle('browser:remove-download', (id) => { const i = downloads.findIndex((d) => d.id === id); if (i >= 0) downloads.splice(i, 1); persistData(); sendState(); });
handle('browser:clear-site-data', async () => { const ses = session.fromPartition(PARTITION); await ses.clearStorageData(); await ses.clearCache(); return true; });
handle('browser:open-devtools', () => { const t = activeTab(); if (t) t.view.webContents.openDevTools({ mode: 'detach' }); });

app.whenReady().then(() => {
  loadPersistedData();
  const ses = session.fromPartition(PARTITION);
  // Explicitly deny site permissions until the browser has a per-site permission UI.
  ses.setPermissionRequestHandler((_webContents, _permission, callback) => callback(false));
  ses.setPermissionCheckHandler(() => false);
  ses.on('will-download', (_event, item) => {
    const record = { id: String(Date.now()) + Math.random().toString(16).slice(2), filename: item.getFilename(), path: item.getSavePath(), state: 'progressing', received: 0, total: item.getTotalBytes() };
    downloads.push(record); persistData(); sendState();
    item.on('updated', () => { record.received = item.getReceivedBytes(); record.total = item.getTotalBytes(); record.state = item.isPaused() ? 'paused' : 'progressing'; schedulePersist(); sendState(); });
    item.once('done', (_e, state) => { record.state = state; record.path = item.getSavePath(); schedulePersist(); sendState(); });
  });
  createWindow();
  app.on('activate', () => { if (BrowserWindow.getAllWindows().length === 0) createWindow(); });
});
app.on('window-all-closed', () => { if (process.platform !== 'darwin') app.quit(); });
app.on('before-quit', () => { clearTimeout(persistTimer); persistTimer = null; persistData(); });
