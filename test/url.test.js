'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const { safeUrl, HOME_URL } = require('../src/url');

test('empty address opens the home page', () => {
  assert.equal(safeUrl('   '), HOME_URL);
});

test('keeps valid HTTP and HTTPS URLs', () => {
  assert.equal(safeUrl('https://example.com/a?q=1'), 'https://example.com/a?q=1');
  assert.equal(safeUrl('http://example.com'), 'http://example.com');
});

test('adds HTTPS to a bare domain', () => {
  assert.equal(safeUrl('example.com'), 'https://example.com');
  assert.equal(safeUrl('example.com:8080/path'), 'https://example.com:8080/path');
});

test('uses HTTP for local development hosts', () => {
  assert.equal(safeUrl('localhost:3000'), 'http://localhost:3000');
  assert.equal(safeUrl('127.0.0.1:5173'), 'http://127.0.0.1:5173');
});

test('turns plain text into a web search', () => {
  assert.equal(safeUrl('black cat browser'), 'https://www.google.com/search?q=black%20cat%20browser');
});

test('does not navigate to executable or local-file schemes', () => {
  assert.equal(safeUrl('javascript:alert(1)'), HOME_URL);
  assert.equal(safeUrl('file:///etc/passwd'), HOME_URL);
  assert.equal(safeUrl('data:text/html,hello'), HOME_URL);
});


test('rejects malformed HTTP addresses and credentialed URLs', () => {
  assert.equal(safeUrl('https://'), HOME_URL);
  assert.equal(safeUrl('https://user:pass@example.com'), HOME_URL);
  assert.equal(safeUrl('https://example.com:99999'), HOME_URL);
});

test('allows only the internal blank about page', () => {
  assert.equal(safeUrl('about:blank'), 'about:blank');
  assert.equal(safeUrl('about:config'), HOME_URL);
});

test('rejects invalid ports, malformed IP addresses and credential URLs', () => {
  assert.equal(safeUrl('https://example.com:65536'), HOME_URL);
  assert.equal(safeUrl('https://999.999.999.999'), HOME_URL);
  assert.equal(safeUrl('https://user@example.com'), HOME_URL);
});

test('does not treat unsupported schemes as search terms', () => {
  assert.equal(safeUrl('ftp://example.com/file'), HOME_URL);
  assert.equal(safeUrl('intent://example.com'), HOME_URL);
  assert.equal(safeUrl('vbscript:msgbox(1)'), HOME_URL);
});

test('a colon after words is a search, not a URL scheme', () => {
  assert.equal(safeUrl('Python: list comprehensions'),
    'https://www.google.com/search?q=' + encodeURIComponent('Python: list comprehensions'));
  assert.equal(safeUrl('file: my notes'),
    'https://www.google.com/search?q=' + encodeURIComponent('file: my notes'));
});

test('unsafe schemes are still blocked when they have no spaces', () => {
  assert.equal(safeUrl('javascript:alert(1)'), HOME_URL);
  assert.equal(safeUrl('file:///etc/passwd'), HOME_URL);
});

test('keeps spaces in an HTTP path by encoding them', () => {
  assert.equal(safeUrl('https://example.com/a b'), 'https://example.com/a%20b');
});

test('normalizes internationalized domain names safely', () => {
  assert.equal(safeUrl('https://bücher.example'), 'https://xn--bcher-kva.example');
});
