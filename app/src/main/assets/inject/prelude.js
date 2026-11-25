// Ytob injector prelude: shared helpers for every module.
// Wrapped page functions report the native source text, so YouTube's checks of
// fetch.toString() and similar still see "[native code]".
var STEALTH = (function () {
  var disguised = new WeakMap();
  var nativeToString = Function.prototype.toString;
  var wrappedToString = function toString() {
    if (disguised.has(this)) return nativeToString.call(disguised.get(this));
    return nativeToString.call(this);
  };
  disguised.set(wrappedToString, nativeToString);
  try {
    Object.defineProperty(Function.prototype, 'toString', {
      configurable: true,
      writable: true,
      value: wrappedToString
    });
  } catch (e) { /* keep the native one */ }
  return {
    disguise: function (wrapper, original) {
      if (typeof wrapper === 'function' && typeof original === 'function') {
        disguised.set(wrapper, original);
      }
      return wrapper;
    }
  };
})();
