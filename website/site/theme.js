// Appearance: light unless this browser picked Dark or Device. Loaded before the styles, so the page never paints in the wrong colours.
(function () {
  var root = document.documentElement, mq = window.matchMedia ? matchMedia("(prefers-color-scheme: dark)") : null, pick = null;
  function valid(v) { return v === "dark" || v === "device" ? v : "light"; }
  function read() { try { pick = valid(JSON.parse(localStorage.getItem("xenon.theme"))); } catch (e) { pick = "light"; } }
  function apply() {
    var dark = pick === "dark" || (pick === "device" && !!mq && mq.matches);
    root.setAttribute("data-theme", dark ? "dark" : "light");
    var meta = document.querySelector('meta[name="theme-color"]'); if (meta) meta.setAttribute("content", dark ? "#18181b" : "#ffffff");
  }
  read(); apply();
  if (mq) { if (mq.addEventListener) mq.addEventListener("change", apply); else if (mq.addListener) mq.addListener(apply); }
  addEventListener("storage", function (e) { if (e.key === "xenon.theme") { read(); apply(); } });      // another open tab changed it
  window.xenonTheme = function (v) {
    if (v !== undefined) { pick = valid(v); try { localStorage.setItem("xenon.theme", JSON.stringify(pick)); } catch (e) {} apply(); }
    return pick;
  };
})();
