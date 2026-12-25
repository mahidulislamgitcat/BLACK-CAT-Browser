'use strict';

const HOME_URL = 'https://www.google.com/';

function safeUrl(input) {
  const value = String(input ?? '').trim();
  if (!value) return HOME_URL;
  if (/^(javascript|file|data|vbscript):/i.test(value)) return HOME_URL;
  if (/^(https?|about):/i.test(value)) return value;
  if (/^(localhost|127\\.0\\.0\\.1)(:\\d+)?([/?#].*)?$/i.test(value)) return 'http://' + value;
  if (/^[\\w-]+(\\.[\\w-]+)+(\\:\\d+)?([/?#].*)?$/i.test(value)) return 'https://' + value;
  return HOME_URL.replace(/\\/$/, '') + '/search?q=' + encodeURIComponent(value);
}

module.exports = { safeUrl, HOME_URL };
