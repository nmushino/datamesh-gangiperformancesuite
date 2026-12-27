'use strict';
/* 記録した通信の入力値を取り出して、CSV のひな形にする */
const SENSITIVE = /pass|token|secret|csrf|auth|key|session/i;

const contentType = step => Object.entries(step.headers || {}).find(([k]) => k.toLowerCase() === 'content-type')?.[1] || '';
const decoded = s => { try { return decodeURIComponent(s.replace(/\+/g, ' ')); } catch { return s; } };

function jsonBody(step) {
  const text = (step.body || '').trim();
  if (!/^[[{]/.test(text)) return null;
  try { return JSON.parse(text); } catch { return null; }
}

/* step の中の「名前と値」を1件ずつ visit する。visit が文字列を返したら、その値を置き換える */
function eachInput(step, visit) {
  const pairs = text => text.split('&').map(part => {
    const at = part.indexOf('=');
    if (at < 0) return part;
    const next = visit(decoded(part.slice(0, at)), decoded(part.slice(at + 1)), false);
    return next == null ? part : part.slice(0, at + 1) + next;
  }).join('&');
  const out = {path: step.path, body: step.body};
  const q = step.path.indexOf('?');
  if (q >= 0) out.path = step.path.slice(0, q + 1) + pairs(step.path.slice(q + 1));
  const json = jsonBody(step);
  if (json) {
    const marks = [];
    const walk = (node, key) => {
      if (node && typeof node === 'object') {
        for (const k of Object.keys(node)) node[k] = walk(node[k], Array.isArray(node) ? key : k);
        return node;
      }
      if (typeof node !== 'string' && typeof node !== 'number') return node;
      const next = visit(key, String(node), typeof node === 'number');
      if (next == null) return node;
      marks.push({next, number: typeof node === 'number'});
      return `__csv${marks.length - 1}__`;
    };
    const changed = walk(json, 'value');
    // 数値は、引用符を付けずに差し込む
    if (marks.length) out.body = JSON.stringify(changed).replace(/"__csv(\d+)__"/g,
      (all, i) => marks[i].number ? marks[i].next : `"${marks[i].next}"`);
  } else if (step.body && (contentType(step).includes('x-www-form-urlencoded') || /^[^=&\s<{]+=[^\s]*$/.test(step.body))) {
    out.body = pairs(step.body);
  }
  return out;
}

/* 同じ名前と値は1つの列にまとめる。既に使っている名前は避ける */
function inputFields(steps, taken = []) {
  const used = new Set([...taken, 'vu', 'uuid']), fields = [];
  steps.forEach((step, index) => eachInput(step, (key, value) => {
    if (!value || value.includes('${') || /[\r\n]/.test(value)) return null;
    let field = fields.find(f => f.key === key && f.value === value);
    if (!field) {
      // ${列名} に使える文字は英数字と . _ - だけ
      const base = /[A-Za-z0-9]/.test(key) ? key.replace(/[^A-Za-z0-9_.-]/g, '_') : 'value';
      let name = base;
      for (let n = 2; used.has(name); n++) name = base + '_' + n;
      used.add(name);
      fields.push(field = {key, value, name, steps: [], sensitive: SENSITIVE.test(key)});
    }
    if (!field.steps.includes(index)) field.steps.push(index);
    return null;
  }));
  return fields;
}

/* 選んだ値を ${列名} に置き換えた path と body を返す */
function useColumns(step, chosen) {
  return eachInput(step, (key, value) => {
    const field = chosen.find(f => f.key === key && f.value === value);
    return field ? '${' + field.name + '}' : null;
  });
}

/* 本文の name=… を ${列名} に置き換える（フォーム形式と JSON） */
function bindField(body, name, column) {
  const key = name.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
  return body
    .replace(new RegExp('(^|&)(' + encodeURIComponent(name).replace(/[.*+?^${}()|[\]\\]/g, '\\$&') + '=)[^&]*', 'g'), (all, at, head) => at + head + '${' + column + '}')
    .replace(new RegExp('("' + key + '"\\s*:\\s*")(?:[^"\\\\]|\\\\.)*"', 'g'), (all, head) => head + '${' + column + '}"');
}

/* 列を選んだ値で埋める。行が足りなければ増やし、値は順に繰り返す */
function fillColumn(csv, column, values) {
  const split = line => line.match(/("(?:[^"]|"")*"|[^,]*)(,|$)/g).slice(0, -1).map(c => c.replace(/,$/, ''));
  const lines = csv.replace(/\r/g, '').split('\n').filter(l => l.trim());
  const head = lines.length ? split(lines[0]) : [];
  const rows = lines.slice(1).map(split);
  const base = rows.length || 1;
  while (rows.length < Math.max(values.length, base)) rows.push(rows.length ? [...rows[rows.length % base]] : []);
  let at = head.findIndex(h => h.replace(/^"|"$/g, '').trim() === column);
  if (at < 0) at = head.push(column) - 1;
  rows.forEach((row, i) => {
    while (row.length < head.length) row.push('');
    row[at] = csvCell(values[i % values.length]);
  });
  return [head.join(','), ...rows.map(r => r.join(','))].join('\n');
}

const csvCell = v => /[",]|^\s|\s$/.test(v) ? '"' + v.replace(/"/g, '""') + '"' : v;

/* 既に CSV があれば列を足す。足した列の値は、記録した値で全行を埋める */
function addColumns(csv, chosen) {
  const lines = csv.replace(/\r/g, '').split('\n').filter(l => l.trim());
  const names = chosen.map(f => csvCell(f.name)).join(','), values = chosen.map(f => csvCell(f.value)).join(',');
  if (!lines.length) return names + '\n' + values;
  const rows = lines.slice(1).length ? lines.slice(1) : [''];
  return [lines[0] + ',' + names, ...rows.map(r => r + ',' + values)].join('\n');
}
