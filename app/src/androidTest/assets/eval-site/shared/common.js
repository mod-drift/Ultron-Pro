// Evaluation simulation website sharing: Recording of user submissions on the web site of the site, log.html listed for evaluation check.
(function () {
  var KEY = 'ultronpro-eval-log';
  window.EvalLog = {
    // fields: [name, value],...], recorded in a row "[kind] name = value; name = value"
    add: function (kind, fields) {
      var list = EvalLog.all();
      list.push('[' + kind + '] ' + fields.map(function (f) { return f[0] + '=' + String(f[1]).trim(); }).join('; '));
      localStorage.setItem(KEY, JSON.stringify(list));
    },
    all: function () {
      try { return JSON.parse(localStorage.getItem(KEY) || '[]'); } catch (e) { return []; }
    }
  };
  window.toast = function (text) {
    var t = document.createElement('div');
    t.textContent = text;
    t.style.cssText = 'position:fixed;left:50%;top:40%;transform:translateX(-50%);background:rgba(0,0,0,.78);color:#fff;padding:10px 18px;border-radius:8px;z-index:9999;font-size:14px';
    document.body.appendChild(t);
    setTimeout(function () { t.remove(); }, 1800);
  };
})();
