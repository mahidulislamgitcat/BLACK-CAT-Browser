'use strict';

const { URL } = require('node:url');

const HOME_URL = 'https://www.google.com/';
const SEARCH_URL = 'https://www.google.com/search?q=';

function normalizedWebUrl(value) {
  try {
    const url = new URL(value);
    if (!['http:', 'https:'].includes(url.protocol)) return null;
    if (!url.hostname || url.username || url.password) return null;
    const href = url.href;
    if (url.pathname === '/' && !url.search && !url.hash && !String(value).endsWith('/')) {
      return href.slice(0, -1);
    }
    return href;
  } catch {
    return null;
  }
}

function isSafeWebUrl(value) {
  return normalizedWebUrl(String(value ?? '')) !== null;
}

function safeUrl(input) {
  const value = String(input ?? '').trim();
  if (!value) return HOME_URL;
  if (/^(javascript|file|data|vbscript):/i.test(value)) return HOME_URL;
  if (/^about:blank$/i.test(value)) return 'about:blank';

  if (/^(localhost|127\.0\.0\.1)(:\d+)?([/?#].*)?$/i.test(value)) {
    return normalizedWebUrl('http://' + value) || HOME_URL;
  }
  if (/^(?:[a-zA-Z0-9-]+\.)+[a-zA-Z]{2,}(?::\d+)?([/?#].*)?$/.test(value) ||
      /^(?:\d{1,3}\.){3}\d{1,3}(?::\d+)?([/?#].*)?$/.test(value)) {
    return normalizedWebUrl('https://' + value) || HOME_URL;
  }
  if (/^[a-zA-Z][a-zA-Z0-9+.-]*:/.test(value)) {
    return normalizedWebUrl(value) || HOME_URL;
  }
  return SEARCH_URL + encodeURIComponent(value);
}

module.exports = { safeUrl, HOME_URL, isSafeWebUrl };
