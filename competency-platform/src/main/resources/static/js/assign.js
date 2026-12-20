'use strict';
/* Assign work form: the four drop-downs follow each other (competency -> sub-competency -> topic -> sub-topic). */
document.addEventListener('DOMContentLoaded', function () {
  var comp = document.getElementById('asComp'); if (!comp) return;
  var sub = document.getElementById('asSub'), topic = document.getElementById('asTopic'), st = document.getElementById('asSubTopic');
  var tree = [];
  function fill(sel, items, empty, useId) {
    sel.innerHTML = '';
    var o = document.createElement('option'); o.value = ''; o.textContent = empty; sel.appendChild(o);
    (items || []).forEach(function (it) {
      var x = document.createElement('option'); x.value = useId ? String(it.id) : it.code; x.textContent = it.code + '  ' + it.name; sel.appendChild(x);
    });
  }
  function find(list, v, useId) { for (var i = 0; i < (list || []).length; i++) if ((useId ? String(list[i].id) : list[i].code) === v) return list[i]; return null; }
  comp.addEventListener('change', function () {
    var c = find(tree, comp.value); fill(sub, c ? c.children : [], 'Any sub-competency'); fill(topic, [], 'Any topic', true); fill(st, [], 'Any sub-topic', true);
  });
  sub.addEventListener('change', function () {
    var c = find(tree, comp.value), s = c ? find(c.children, sub.value) : null; fill(topic, s ? s.children : [], 'Any topic', true); fill(st, [], 'Any sub-topic', true);
  });
  topic.addEventListener('change', function () {
    var c = find(tree, comp.value), s = c ? find(c.children, sub.value) : null, t = s ? find(s.children, topic.value, true) : null;
    fill(st, t ? t.children : [], 'Any sub-topic', true);
  });
  fetch('/questions/explorer/api/tree', { credentials: 'same-origin', headers: { Accept: 'application/json' } })
    .then(function (r) { return r.ok ? r.json() : []; })
    .then(function (t) { tree = t; fill(comp, t, 'Choose'); comp.required = true; });
});
