'use strict';

const $ = (id) => document.getElementById(id);
const api = window.browserAPI;
let state = { tabs: [], bookmarks: [], history: [], downloads: [], activeId: null };
let toastTimer;

function toast(message) {
  const node = $('toast'); node.textContent = message; node.classList.add('visible');
  clearTimeout(toastTimer); toastTimer = setTimeout(() => node.classList.remove('visible'), 2400);
}
function active() { return state.tabs.find((tab) => tab.id === state.activeId); }
function escapeHtml(value) {
  return String(value ?? '').replace(/[&<>"']/g, (ch) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[ch]));
}
function renderTabs() {
  $('tabs').innerHTML = state.tabs.map((tab) => `
    <div class="tab ${tab.id === state.activeId ? 'active' : ''}" role="tab" aria-selected="${tab.id === state.activeId}" data-id="${tab.id}">
      <span class="tab-spinner ${tab.loading ? 'spinning' : ''}">${tab.loading ? '◌' : '●'}</span>
      <span class="tab-title">${escapeHtml(tab.title || 'New tab')}</span>
      <button class="tab-close" data-close="${tab.id}" aria-label="Close tab" title="Close tab">×</button>
    </div>`).join('');
}
function renderToolbar() {
  const tab = active();
  // Do not overwrite what the user is typing; download progress and other state
  // updates re-render the toolbar many times per second.
  const address = $('address');
  if (document.activeElement !== address) {
    address.value = tab?.url && tab.url !== 'about:blank' ? tab.url : '';
  }
  $('back').disabled = !tab?.canGoBack;
  $('forward').disabled = !tab?.canGoForward;
  $('reload').textContent = tab?.loading ? '×' : '↻';
  $('reload').title = tab?.loading ? 'Stop loading' : 'Reload';
  $('bookmark').textContent = tab?.isBookmarked ? '★' : '☆';
  $('security-icon').textContent = tab?.url?.startsWith('https:') ? '▣' : '◈';
  $('security-icon').classList.toggle('secure', !!tab?.url?.startsWith('https:'));
}
function renderBookmarks() {
  $('bookmarks-bar').innerHTML = state.bookmarks.length
    ? state.bookmarks.map((b, i) => `<button class="bookmark-chip" data-bookmark="${i}" title="${escapeHtml(b.url)}">★ ${escapeHtml(b.title || b.url)}</button>`).join('')
    : '<span class="bookmark-empty">Your saved pages will appear here</span>';
}
function render() { renderTabs(); renderToolbar(); renderBookmarks(); }
function panel(name) {
  $('menu-panel').hidden = true;
  const titles = { history: 'History', bookmarks: 'Bookmarks', downloads: 'Downloads', 'clear-data': 'Clear browsing data' };
  $('panel').hidden = false;
  $('panel-kicker').textContent = name === 'downloads' ? 'ACTIVITY' : 'LIBRARY';
  $('panel-title').textContent = titles[name] || 'Library';
  $('clear-panel').hidden = name !== 'history';
  const content = $('panel-content');
  if (name === 'history') {
    content.innerHTML = state.history.length ? state.history.map((item) => `<button class="list-item" data-url="${escapeHtml(item.url)}"><span class="list-title">${escapeHtml(item.title)}</span><span class="list-url">${escapeHtml(item.url)}</span></button>`).join('') : '<p class="empty-state">No browsing history yet.</p>';
  } else if (name === 'bookmarks') {
    content.innerHTML = state.bookmarks.length ? state.bookmarks.map((item) => `<button class="list-item" data-url="${escapeHtml(item.url)}"><span class="list-title">★ ${escapeHtml(item.title)}</span><span class="list-url">${escapeHtml(item.url)}</span></button>`).join('') : '<p class="empty-state">No bookmarks saved yet.</p>';
  } else if (name === 'downloads') {
    content.innerHTML = state.downloads.length ? state.downloads.map((item) => `<div class="list-item download-item"><span class="list-title">${escapeHtml(item.filename)}</span><span class="list-url">${escapeHtml(item.state)} · ${Math.round(item.received / Math.max(1,item.total) * 100)}%</span><span class="download-actions"><button data-open-download="${escapeHtml(item.id)}">Open</button><button data-reveal-download="${escapeHtml(item.id)}">Show</button></span></div>`).join('') : '<p class="empty-state">No downloads yet.</p>';
  } else {
    content.innerHTML = '<p class="empty-state">Clear browsing history and site storage for this browser profile?</p><button id="confirm-clear" class="danger-button">Clear browsing data</button>';
  }
}
function hidePanels() { $('panel').hidden = true; $('menu-panel').hidden = true; }
function navigate() {
  const value = $('address').value.trim(); if (!value) return;
  hidePanels(); api.navigate(value);
}
$('address-form').addEventListener('submit', (e) => { e.preventDefault(); navigate(); });
$('back').addEventListener('click', () => api.back());
$('forward').addEventListener('click', () => api.forward());
$('reload').addEventListener('click', () => active()?.loading ? api.stop() : api.reload());
$('home').addEventListener('click', () => api.home());
$('new-tab').addEventListener('click', () => api.newTab({}));
$('bookmark').addEventListener('click', async () => { await api.toggleBookmark(); toast('Bookmark updated'); });
$('downloads').addEventListener('click', () => panel('downloads'));
$('menu-button').addEventListener('click', () => { $('menu-panel').hidden = !$('menu-panel').hidden; $('panel').hidden = true; });
$('close-panel').addEventListener('click', hidePanels);
$('clear-panel').addEventListener('click', async () => { await api.clearHistory(); toast('History cleared'); panel('history'); });
$('tabs').addEventListener('click', (e) => {
  const close = e.target.closest('[data-close]');
  if (close) { e.stopPropagation(); api.closeTab(Number(close.dataset.close)); return; }
  const tab = e.target.closest('[data-id]'); if (tab) api.switchTab(Number(tab.dataset.id));
});
$('bookmarks-bar').addEventListener('click', (e) => {
  const chip = e.target.closest('[data-bookmark]'); if (chip) api.navigate(state.bookmarks[Number(chip.dataset.bookmark)]?.url);
});
$('menu-panel').addEventListener('click', (e) => {
  const button = e.target.closest('[data-action]'); if (!button) return;
  const action = button.dataset.action; $('menu-panel').hidden = true;
  if (action === 'new-tab') api.newTab({});
  else if (action === 'history' || action === 'downloads' || action === 'bookmarks') panel(action);
  else if (action === 'restore') api.restoreClosed().then((ok) => { if (!ok) toast('No recently closed tab'); });
  else if (action === 'clear-data') panel('clear-data');
  else if (action === 'devtools') api.openDevTools();
});
$('panel-content').addEventListener('click', async (e) => {
  const url = e.target.closest('[data-url]'); if (url) { api.navigate(url.dataset.url); hidePanels(); return; }
  const open = e.target.closest('[data-open-download]'); if (open) api.openDownload(open.dataset.openDownload, false);
  const reveal = e.target.closest('[data-reveal-download]'); if (reveal) api.openDownload(reveal.dataset.revealDownload, true);
  if (e.target.id === 'confirm-clear') { await api.clearHistory(); await api.clearSiteData(); toast('Browsing data cleared'); panel('history'); }
});
$('find-input').addEventListener('input', (e) => api.find(e.target.value));
$('find-next').addEventListener('click', () => api.findNext($('find-input').value));
$('find-prev').addEventListener('click', () => api.findPrevious($('find-input').value));
function closeFind() { api.stopFind(); $('find-bar').hidden = true; }
$('find-close').addEventListener('click', closeFind);

document.addEventListener('keydown', (e) => {
  const mod = e.ctrlKey || e.metaKey;
  if (mod && e.shiftKey && e.key.toLowerCase() === 't') { e.preventDefault(); api.restoreClosed().then((ok) => { if (!ok) toast('No recently closed tab'); }); }
  else if (mod && e.key.toLowerCase() === 'l') { e.preventDefault(); $('address').focus(); $('address').select(); }
  else if (mod && e.key.toLowerCase() === 't') { e.preventDefault(); api.newTab({}); }
  else if (mod && e.key.toLowerCase() === 'w') { e.preventDefault(); if (active()) api.closeTab(state.activeId); }
  else if (mod && e.key.toLowerCase() === 'r') { e.preventDefault(); api.reload(); }
  else if (mod && e.key.toLowerCase() === 'd') { e.preventDefault(); api.toggleBookmark(); }
  else if (mod && e.key.toLowerCase() === 'h') { e.preventDefault(); panel('history'); }
  else if (mod && e.shiftKey && e.key.toLowerCase() === 'o') { e.preventDefault(); panel('bookmarks'); }
  else if (mod && e.key.toLowerCase() === 'j') { e.preventDefault(); panel('downloads'); }
  else if (mod && e.key.toLowerCase() === 'f') { e.preventDefault(); $('find-bar').hidden = false; $('find-input').focus(); $('find-input').select(); }
  else if (e.key === 'Escape' && !$('find-bar').hidden) closeFind();
  else if (e.altKey && e.key === 'ArrowLeft') api.back();
  else if (e.altKey && e.key === 'ArrowRight') api.forward();
});
api.onState((next) => { state = next; render(); if (!$('panel').hidden) { const title = $('panel-title').textContent; if (title === 'History') panel('history'); else if (title === 'Downloads') panel('downloads'); else if (title === 'Bookmarks') panel('bookmarks'); } });
api.getState().then((next) => { state = next; render(); }).catch(() => toast('Could not initialize browser UI'));
