'use strict';
// The Android host passes the app locale. WebView's navigator.language stays the device
// locale, so Auto inside the engine would ignore Settings → Language.
(function () {
  var tag = new URLSearchParams(location.search).get('lang');
  if (!tag) return;
  var languages = [tag];
  function define(name, get) {
    try { Object.defineProperty(Navigator.prototype, name, { configurable: true, get: get }); }
    catch (e) {}
  }
  define('language', function () { return tag; });
  define('languages', function () { return languages.slice(); });
})();
