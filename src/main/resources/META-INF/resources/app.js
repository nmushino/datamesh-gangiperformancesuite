'use strict';
const view = document.getElementById('view');
const $ = id => document.getElementById(id);
let timer = null;
let seed = Math.floor(Math.random() * 1e9);

async function api(path, options = {}) {
  const res = await fetch('/api' + path, {
    method: options.method || 'GET',
    headers: {'Content-Type': 'application/json', 'X-Gangi': '1', 'X-Requested-With': 'JavaScript'},
    body: options.body === undefined ? undefined : JSON.stringify(options.body)
  });
  // ログインの期限が切れたら、読み込み直してログイン画面へ
  if (res.status === 499) { location.reload(); throw new Error('ログインし直します'); }
  if (res.status === 204) return null;
  const data = await res.json().catch(() => null);
  if (!res.ok) throw new Error((data && data.message) || 'HTTP ' + res.status);
  return data;
}

function say(text) {
  const box = $('message');
  box.textContent = text || '';
  box.hidden = !text;
  if (text) window.scrollTo(0, 0);
}
const guard = fn => async (...args) => {
  try { say(''); await fn(...args); } catch (e) { say(e.message); }
};

function chart(label, values, total, {goal, step} = {}) {
  const max = Math.max(1, goal || 0, ...values) * 1.1;
  const x = i => 56 + 470 * i / Math.max(1, values.length - (step ? 0 : 1));
  const y = v => 210 - 190 * v / max;
  const points = values.map((v, i) => step ? `${x(i)},${y(v)} ${x(i + 1)},${y(v)}` : `${x(i)},${y(v)}`).join(' ');
  const num = v => v >= 10 ? Math.round(v) : v.toFixed(1);
  return `<section><h2>${label}</h2><svg viewBox="0 0 540 240" role="img" aria-label="${label}">
    ${[0, .5, 1].map(f => `<line x1="56" x2="526" y1="${y(max * f)}" y2="${y(max * f)}" stroke="#e1e6ea"/>
      <text x="48" y="${y(max * f) + 4}" text-anchor="end" font-size="13" fill="#52606d">${num(max * f)}</text>`).join('')}
    ${goal ? `<line x1="56" x2="526" y1="${y(goal)}" y2="${y(goal)}" stroke="#8a4b00" stroke-dasharray="5 4"/>` : ''}
    <polyline points="${points}" fill="none" stroke="#1b57b8" stroke-width="2.5" stroke-linejoin="round"/>
    <text x="56" y="232" font-size="13" fill="#52606d">0:00</text>
    <text x="526" y="232" text-anchor="end" font-size="13" fill="#52606d">${total}</text></svg></section>`;
}

/* 操作のアイコン。文字と並べて使うので、読み上げには含めない */
const ICONS = {
  preview: '<path d="M2.5 12S6 5.5 12 5.5 21.5 12 21.5 12 18 18.5 12 18.5 2.5 12 2.5 12z"/><circle cx="12" cy="12" r="2.8"/>',
  edit: '<path d="M16.5 3.5a2.1 2.1 0 0 1 3 3L8 18l-4 1 1-4z"/><path d="M14.5 5.5l3 3"/>',
  run: '<path class="solid" d="M8 5.5v13a1 1 0 0 0 1.5.9l10-6.5a1 1 0 0 0 0-1.8l-10-6.5A1 1 0 0 0 8 5.5z"/>',
  remove: '<path d="M4 6.5h16M9.5 6V4.5a1 1 0 0 1 1-1h3a1 1 0 0 1 1 1V6M6.5 6.5l.8 12.6a1.5 1.5 0 0 0 1.5 1.4h6.4a1.5 1.5 0 0 0 1.5-1.4l.8-12.6M10 11v5.5M14 11v5.5"/>'
};
const icon = name => `<svg class="icon" viewBox="0 0 24 24" aria-hidden="true">${ICONS[name]}</svg>`;

/* ---- ドメイン ---- */
const hostOf = url => { try { return new URL(url).hostname.toLowerCase(); } catch { return ''; } };
const covers = (domain, host) => domain.startsWith('*.') ? host.endsWith(domain.slice(1)) : host === domain;
/* 新しいシナリオの対象URLの初期値 */
const domainUrl = d => d === 'localhost' || d === '127.0.0.1' ? `http://${d}:8088` : 'https://' + d.replace(/^\*\./, '');
let domain = null;

async function domains() {
  const [hosts, list] = await Promise.all([api('/hosts'), api('/scenarios')]);
  view.innerHTML = `<div><h1>ドメイン登録</h1><div class="muted">最初に、試験する対象のドメインを登録します。次に、ドメインごとにシナリオを作り、テストを実行します。</div></div>
  <section><h2>ドメインを登録する</h2>
    <div class="grid"><div><label for="hh">ドメイン（URL を貼っても使えます）</label><input id="hh" placeholder="shop.example.com" autocomplete="off"></div>
      <div><label for="hm">メモ</label><input id="hm" autocomplete="off"></div></div>
    <p class="muted">ポート番号は区別しません。手元のダミー店は <code>localhost</code> を登録します。</p>
    <label class="check"><input type="checkbox" id="hc">対象は自分が管理している、または許可を得た環境です</label>
    <div class="actions"><button class="primary" id="addHost">ドメインを登録</button></div></section>
  <section class="scenarios"><h2>登録済みドメイン <span class="count">${hosts.length}件</span></h2>
    ${hosts.length ? table(['ドメイン', 'メモ', 'シナリオ', '登録日時', '操作'], hosts.map(h => [`<strong>${esc(h.host)}</strong>`, esc(h.note),
      `<button type="button" class="steps" data-list="${esc(h.host)}" aria-label="${esc(h.host)} の登録済みシナリオを表示">${list.filter(x => covers(h.host, hostOf(x.baseUrl))).length}件 一覧</button>`,
      h.addedAt ? esc(new Date(h.addedAt).toLocaleString('ja-JP')) : '—',
      `<span class="ops"><a class="op primary" href="#scenarios/${encodeURIComponent(h.host)}">${icon('edit')}シナリオ作成</a>${h.fixed
        ? '<span class="muted">起動時の指定</span>' : `<a class="op danger" href="#" data-unhost="${esc(h.host)}">${icon('remove')}削除</a>`}</span>`]))
      : '<p class="muted">まだありません。上の欄で登録してください。</p>'}</section>
  <dialog id="scenarioDialog" class="wide" aria-label="登録済みシナリオ"></dialog>`;
  view.querySelectorAll('[data-list]').forEach(b => b.onclick = () => {
    const host = b.dataset.list, dialog = $('scenarioDialog');
    const found = list.filter(x => covers(host, hostOf(x.baseUrl)));
    dialog.innerHTML = `<h2>登録済みシナリオ（${esc(host)}） <span class="count">${found.length}件</span></h2>${found.length ? table(['名前', '対象', 'ステップ', '操作'], found.map(x => [
        `<strong>${esc(x.name)}</strong>`, `<span class="muted">${esc(x.baseUrl)}</span>`, x.steps.length,
        `<span class="ops"><a class="op primary" href="#test/${x.id}">${icon('run')}テスト実行</a><a class="op" href="#preview/${x.id}">${icon('preview')}プレビュー</a><a class="op" href="#edit/${x.id}">${icon('edit')}編集</a></span>`]))
      : '<p class="muted">このドメインのシナリオは、まだありません。</p>'}
      <div class="actions"><a class="button" href="#scenarios/${encodeURIComponent(host)}">シナリオ作成</a><button type="button" id="closeList">閉じる</button></div>`;
    $('closeList').onclick = () => dialog.close();
    // 外側を押しても閉じる
    dialog.onclick = e => { if (e.target === dialog) dialog.close(); };
    dialog.showModal();
  });
  $('addHost').onclick = guard(async () => {
    await api('/hosts', {method: 'POST', body: {host: $('hh').value, note: $('hm').value, consent: $('hc').checked}});
    await domains();
  });
  view.querySelectorAll('[data-unhost]').forEach(a => a.onclick = guard(async e => {
    e.preventDefault();
    if (!confirm(a.dataset.unhost + ' を削除しますか？このドメインのシナリオは残りますが、登録し直すまで実行できません。')) return;
    await api('/hosts/' + encodeURIComponent(a.dataset.unhost), {method: 'DELETE'});
    await domains();
  }));
}

/* ---- シナリオ ---- */
const droneshopSample = baseUrl => ({
  name: 'droneshop で注文する', baseUrl, csv: '',
  steps: [
    {name: '1 店の画面', method: 'GET', path: '/', headers: {}, body: null, expectStatus: '200', expectText: '', extracts: [], thinkMinMs: 1000, thinkMaxMs: 3000},
    {name: '2 注文する', method: 'POST', path: '/order', headers: {'Content-Type': 'application/json'},
      body: JSON.stringify({commandType: 'PLACE_ORDER', id: '${uuid}', orderSource: 'WEB', storeId: 'TOKYO',
        qdca10Items: [{itemId: '${uuid}', name: 'load-${vu}', item: 'QDC_A101', price: 135.5}], qdca10proItems: []}),
      expectStatus: '202', expectText: '', extracts: [], thinkMinMs: 2000, thinkMaxMs: 5000}
  ]
});

/* シナリオを JSON ファイルに書き出す。別の環境では「書き出したファイルから登録」で読み込む */
function exportScenario(s) {
  const file = {format: 'gangi-scenario', version: 1, name: s.name, baseUrl: s.baseUrl, steps: s.steps, csv: s.csv};
  const link = document.createElement('a');
  link.href = URL.createObjectURL(new Blob([JSON.stringify(file, null, 2)], {type: 'application/json'}));
  link.download = `${s.name.replace(/[\\/:*?"<>|]/g, '_')}.scenario.json`;
  link.click();
  setTimeout(() => URL.revokeObjectURL(link.href), 1000);
  say('書き出しました。テストデータの CSV と、伏せていない値はファイルに含まれます。');
}

async function scenarios(selected) {
  const [all, hosts, record] = await Promise.all([api('/scenarios'), api('/hosts'), api('/record')]);
  if (!hosts.length) {
    view.innerHTML = `<div><h1>シナリオ作成</h1></div><section><p>シナリオを作る前に、対象のドメインを登録してください。</p>
      <div class="actions"><a class="button" href="#domains">ドメインを登録する</a></div></section>`;
    return;
  }
  if (selected) domain = decodeURIComponent(selected);
  if (!hosts.some(h => h.host === domain)) domain = hosts[0].host;
  const list = all.filter(x => covers(domain, hostOf(x.baseUrl)));
  const orphans = all.filter(x => !hosts.some(h => covers(h.host, hostOf(x.baseUrl))));
  const siteUrl = domainUrl(domain);
  view.innerHTML = `
  <div><h1>シナリオ作成</h1><div class="muted">ブラウザを動作させてシナリオ取得するか、取得済みブラウザ操作の記録（HAR）を取り込み、軽いHTTP通信として再生します。
</div></div>
  <section><label for="dm">ドメイン</label><select id="dm">${hosts.map(h =>
    `<option value="${esc(h.host)}" ${h.host === domain ? 'selected' : ''}>${esc(h.host)}${h.note ? '（' + esc(h.note) + '）' : ''}</option>`).join('')}</select>
    <p class="muted">下で作るシナリオと一覧は、このドメインのものです。<a href="#domains">ドメインを追加する</a></p></section>
  <section><h2>画面を操作して記録する</h2>
    ${!record.available ? '<p class="muted">記録用ブラウザ（recorder コンテナ）に接続できないため、今は使えません。下の「記録を取り込む」は使えます。</p>'
      : record.recording ? `<p>「${esc(record.name)}」を記録中です（${esc(record.url)}）。</p>
        <div class="actions"><button class="primary" id="recOpen">記録の画面を開く</button><button id="recCancel">記録を中止</button></div>`
      : `<p class="muted">記録用の画面が開きます。そこで普段どおり操作して「終了して登録」を押すと、シナリオになります。注文などの操作は実際に実行されます。</p>
        <label for="rn">シナリオ名</label><input id="rn" value="order">
        <label for="ru">対象URL</label><input id="ru" value="${esc(siteUrl)}">
        <p class="muted">手元の PC で記録する場合の同じ操作：<br><code id="rcmd"></code></p>
        <label class="check"><input type="checkbox" id="rStatic" checked>画像・CSS・JavaScript・フォントを除く</label>
        <label class="check"><input type="checkbox" id="rMask" checked>パスワードと認証情報を伏せる</label>
        <label class="check"><input type="checkbox" id="rCsrf" checked>CSRF・ログインのトークンと hidden の値を自動で引き継ぐ</label>
        <div class="actions"><button class="primary" id="recStart">記録を始める</button><button id="recBlank">空のシナリオを作る</button></div>
        <p class="muted">「空のシナリオを作る」は、記録せずに、対象URLを開くステップだけのシナリオを作ります。続きは編集画面で入力します。</p>`}
  </section>
  <section class="scenarios"><h2>登録済みシナリオ（${esc(domain)}） <span class="count">${list.length}件</span></h2>${list.length ? table(['名前', '対象', 'ステップ', '操作'], list.map(s => [
      `<strong>${esc(s.name)}</strong>`, `<span class="muted">${esc(s.baseUrl)}</span>`, `<span class="steps">${s.steps.length}</span>`,
      `<span class="ops"><a class="op primary" href="#test/${s.id}">${icon('run')}テスト実行</a><a class="op" href="#preview/${s.id}">${icon('preview')}プレビュー</a><a class="op" href="#" data-export="${s.id}">書き出し</a><a class="op" href="#edit/${s.id}">${icon('edit')}編集</a><a class="op danger" href="#" data-del="${s.id}" aria-label="${esc(s.name)} を削除">${icon('remove')}削除</a></span>`]))
      : '<p class="muted">このドメインのシナリオは、まだありません。</p>'}</section>
  <div class="cols">
    <section><h2>記録を取り込む</h2>
      <p class="muted">記録：<code>npx playwright codegen --save-har=order.har &lt;URL&gt;</code></p>
      <label for="nm">シナリオ名</label><input id="nm">
      <label for="har">HARファイル</label><input id="har" type="file" accept=".har,.json">
      <label class="check"><input type="checkbox" id="oStatic" checked>画像・CSS・JavaScript・フォントを除く</label>
      <label class="check"><input type="checkbox" id="oMask" checked>パスワードと認証情報を伏せる</label>
      <label class="check"><input type="checkbox" id="oCsrf" checked>CSRF・ログインのトークンと hidden の値を自動で引き継ぐ</label>
      <div class="muted">最初に残った通信と違うドメインは、常に除きます。</div>
      <div class="actions"><button class="primary" id="import">取り込む</button></div></section>
    <section><h2>テンプレートから作る</h2>
      <label for="tpl">テンプレート</label><select id="tpl"><option value="droneshop">droneshop の例</option><option value="file">テンプレートファイルを選ぶ</option></select>
      <div id="tplFileBox" hidden><label for="tplFile">テンプレートファイル（「書き出し」で保存した JSON）</label><input id="tplFile" type="file" accept=".json"></div>
      <label for="su">対象URL</label><input id="su" value="${esc(siteUrl)}">
      <p class="muted" id="tplNote">店の画面を開いて1件注文する2ステップです。実行すると注文データが実際に作られます。</p>
      <div class="actions"><button id="sample">シナリオを作る</button></div></section>
  </div>
  <section><h2>書き出したファイルから登録</h2>
    <p class="muted">「書き出し」で保存した JSON を読み込みます。対象のドメインは先に登録してください。<code>\${secret.名前}</code> の値はファイルに含まれないため、環境変数で設定します。</p>
    <label for="jf">シナリオの JSON ファイル</label><input id="jf" type="file" accept=".json">
    <label for="ju">対象URL（空欄ならファイルのまま）</label><input id="ju">
    <div class="actions"><button id="jimport">登録する</button></div></section>
  ${list.length > 1 ? `<section><h2>シナリオを統合する</h2>
    <p class="muted">1つ目のステップの後ろに2つ目のステップをつないで、新しいシナリオを作ります。元の2つは残ります。値の名前が重なるときは、2つ目の名前の後ろに「_2」を付けます。</p>
    <label for="m1">1つ目（先に実行する）</label><select id="m1">${list.map(s => `<option value="${s.id}">${esc(s.name)}</option>`).join('')}</select>
    <label for="m2">2つ目（後に実行する）</label><select id="m2">${list.map((s, i) => `<option value="${s.id}" ${i === 1 ? 'selected' : ''}>${esc(s.name)}</option>`).join('')}</select>
    <label for="mn">統合後のシナリオ名</label><input id="mn">
    <div class="actions"><button id="merge">統合して保存</button></div></section>` : ''}
  ${orphans.length ? `<section><h2>ドメインが未登録のシナリオ</h2><p class="muted">ドメインを登録すると使えるようになります。</p>
    ${table(['名前', '対象'], orphans.map(x => [esc(x.name), esc(x.baseUrl)]))}<div class="actions"><a class="button" href="#domains">ドメインを登録する</a></div></section>` : ''}`;
  $('dm').onchange = () => { location.hash = 'scenarios/' + encodeURIComponent($('dm').value); };
  if ($('merge')) {
    $('merge').onclick = guard(async () => {
      const name = $('mn').value.trim() || [$('m1'), $('m2')].map(s => s.selectedOptions[0].textContent).join(' + ');
      const saved = await api('/scenarios/merge', {method: 'POST', body: {first: $('m1').value, second: $('m2').value, name}});
      location.hash = 'edit/' + saved.id;
    });
  }
  if ($('recStart')) {
    const command = () => $('rcmd').textContent = 'npx playwright codegen --save-har=order.har ' + $('ru').value.trim();
    $('ru').oninput = command;
    command();
    // シナリオ名と対象URLだけで作る。URL のパスは最初のステップにして、対象はホストまでにする
    $('recBlank').onclick = guard(async () => {
      let url;
      try { url = new URL($('ru').value.trim()); } catch (e) { throw new Error('対象URLが正しくありません'); }
      const path = url.pathname + url.search;
      const saved = await api('/scenarios', {method: 'POST', body: {name: $('rn').value, baseUrl: url.origin, csv: '',
        steps: [{name: `1 GET ${url.pathname}`, method: 'GET', path, headers: {}, extracts: [], thinkMinMs: 500, thinkMaxMs: 1500}]}});
      location.hash = 'edit/' + saved.id;
    });
    $('recStart').onclick = guard(async () => {
      // ポップアップは、クリックの直後に開かないと止められる
      const popup = window.open('', 'gangi-record', 'width=1320,height=940');
      if (!popup) throw new Error('ポップアップが止められました。このサイトのポップアップを許可してください');
      try {
        await api('/record/start', {method: 'POST', body: {name: $('rn').value, url: $('ru').value,
          skipStatic: $('rStatic').checked, mask: $('rMask').checked, detectCsrf: $('rCsrf').checked}});
      } catch (e) { popup.close(); throw e; }
      popup.location = 'record.html';
      await scenarios();
    });
  }
  if ($('recOpen')) {
    $('recOpen').onclick = () => window.open('record.html', 'gangi-record', 'width=1320,height=940');
    $('recCancel').onclick = guard(async () => { await api('/record/cancel', {method: 'POST'}); await scenarios(); });
  }
  $('import').onclick = guard(async () => {
    const file = $('har').files[0];
    if (!file) throw new Error('HARファイルを選んでください');
    const result = await api('/scenarios/import', {method: 'POST', body: {
      name: $('nm').value || file.name, har: JSON.parse(await file.text()),
      skipStatic: $('oStatic').checked, mask: $('oMask').checked, detectCsrf: $('oCsrf').checked}});
    location.hash = 'edit/' + result.scenario.id;
    setTimeout(() => say([`${result.scenario.steps.length}ステップを取り込みました（除外 ${result.skipped}件）`, ...result.warnings].join('\n')), 300);
  });
  $('jimport').onclick = guard(async () => {
    const file = $('jf').files[0];
    if (!file) throw new Error('シナリオの JSON ファイルを選んでください');
    const saved = await addFromFile(file, $('ju').value.trim());
    location.hash = 'edit/' + saved.id;
    setTimeout(() => say(`「${saved.name}」を登録しました`), 300);
  });
  view.querySelectorAll('[data-export]').forEach(a => a.onclick = e => {
    e.preventDefault();
    exportScenario(list.find(x => x.id === a.dataset.export));
  });
  $('tpl').onchange = () => {
    const file = $('tpl').value === 'file';
    $('tplFileBox').hidden = !file;
    $('tplNote').hidden = file;
    // ファイルのときは、空欄ならファイルの対象URLを使う
    $('su').value = file ? '' : siteUrl;
    $('su').placeholder = file ? '空欄ならファイルのまま' : '';
  };
  $('sample').onclick = guard(async () => {
    if ($('tpl').value === 'file') {
      const file = $('tplFile').files[0];
      if (!file) throw new Error('テンプレートファイルを選んでください');
      const saved = await addFromFile(file, $('su').value.trim());
      location.hash = 'edit/' + saved.id;
      setTimeout(() => say(`「${saved.name}」を登録しました`), 300);
      return;
    }
    await api('/scenarios', {method: 'POST', body: droneshopSample($('su').value)});
    await scenarios();
  });
  view.querySelectorAll('[data-del]').forEach(a => a.onclick = guard(async e => {
    e.preventDefault();
    if (!confirm('このシナリオを削除しますか？')) return;
    await api('/scenarios/' + a.dataset.del, {method: 'DELETE'});
    await scenarios();
  }));
}

/* 「書き出し」の JSON を読んでシナリオにする。baseUrl が空ならファイルの対象URL */
async function addFromFile(file, baseUrl) {
  let data;
  try { data = JSON.parse(await file.text()); } catch (e) { throw new Error('JSON として読めないファイルです'); }
  if (data?.format !== 'gangi-scenario' || data.version !== 1) {
    // 何を選んだのかが分かるように、ファイルの種類ごとに案内する
    if (data?.log?.entries) throw new Error('これは HAR ファイルです。「記録を取り込む」で読み込んでください');
    if (data?.products || data?.clusters) throw new Error('これは監視やデータプロダクトの定義ファイルで、シナリオではありません。定義ファイルは「監視Pod」で登録します');
    throw new Error('シナリオのファイルではありません。シナリオ一覧の「書き出し」で保存した JSON を選んでください');
  }
  return api('/scenarios', {method: 'POST', body: {name: data.name, baseUrl: baseUrl || data.baseUrl, steps: data.steps, csv: data.csv}});
}

/* 記録の画面（ポップアップ）から呼ばれる */
function showRecorded(result) {
  location.hash = 'edit/' + result.scenario.id;
  setTimeout(() => say([`${result.scenario.steps.length}ステップを登録しました（除外 ${result.skipped}件）`, ...result.warnings].join('\n')), 300);
}

/* 受けた HTML を画面として描く。枠は sandbox でスクリプトと送信を止め、読み込むのは対象の画像と CSS だけにする */
function framed(html, url) {
  const origin = new URL(url).origin;
  const policy = `default-src 'none'; style-src ${origin} 'unsafe-inline'; img-src ${origin} data:; font-src ${origin} data:`;
  const head = `<meta http-equiv="Content-Security-Policy" content="${policy}"><base href="${esc(url)}" target="_blank">`;
  // 文字化けや quirks 表示を避けるため、doctype は先頭に残す
  const doctype = /^\s*<!doctype[^>]*>/i.exec(html)?.[0] || '<!doctype html>';
  const rest = html.replace(/^\s*<!doctype[^>]*>/i, '').replace(/<meta[^>]+http-equiv\s*=\s*["']?refresh[^>]*>/gi, '');
  return doctype + head + rest;
}

/* 受けた画面は入力前のものなので、あとのステップで送る値をフォームに入れて見せる。入れた値が無ければ null */
function filled(html, url, later) {
  const doc = new DOMParser().parseFromString(html, 'text/html');
  let changed = false;
  doc.querySelectorAll('form').forEach(form => {
    const method = (form.getAttribute('method') || 'get').toUpperCase();
    const action = new URL(form.getAttribute('action') || url, url);
    // このフォームを送る、最初のステップ
    const next = later.find(s => s.method === method && URL.canParse(s.url) && new URL(s.url).pathname === action.pathname);
    if (!next) return;
    const sent = method === 'GET' ? new URL(next.url).searchParams : new URLSearchParams(next.body || '');
    [...form.elements].forEach(field => {
      // 隠し項目と、まだ決まらない値 (${…}) はそのまま
      const values = sent.getAll(field.name).filter(v => !v.includes('${'));
      if (!field.name || !values.length || field.type === 'hidden' || field.type === 'password' || field.type === 'file') return;
      if (field.tagName === 'SELECT') {
        [...field.options].forEach(o => o.toggleAttribute('selected', values.includes(o.value)));
      } else if (field.type === 'checkbox' || field.type === 'radio') {
        field.toggleAttribute('checked', values.includes(field.value));
      } else if (field.tagName === 'TEXTAREA') {
        field.textContent = values[0];
      } else {
        field.setAttribute('value', values[0]);
      }
      changed = true;
    });
  });
  return changed ? '<!doctype html>' + doc.documentElement.outerHTML : null;
}

/* 表示中の実行結果を、1つの HTML にする。内容は画面と同じ（認証のヘッダーと秘密の値は伏せた後のもの） */
async function savePreview(scenario, r) {
  const css = await (await fetch('app.css')).text();
  const now = new Date();
  const block = (label, text) => text ? `<div class="muted">${label}</div><pre>${esc(text)}</pre>` : '';
  const data = r.rowCount ? r.columns.map((name, i) => `${name}=${r.rows[r.row]?.[i] ?? ''}`).join('\n') : '';
  const steps = r.steps.map((st, i) => {
    const page = st.page && framed(filled(st.page, st.url, r.steps.slice(i + 1)) || st.page, st.url);
    return `<section><h2>${esc(st.name)}　${st.ok == null ? '' : st.ok ? '✓ 成功' : '✕ 失敗'}${st.status ? `　HTTP ${st.status}　${st.ms} ms` : ''}</h2>
      ${st.error ? `<p class="ng">${esc(st.error)}</p>` : ''}<pre>${esc(st.method)} ${esc(st.url)}</pre>
      ${block('ヘッダー', Object.entries(st.headers).map(([k, v]) => `${k}: ${v}`).join('\n'))}${block('送信内容', st.body)}
      ${page ? `<div class="muted">画面</div><iframe class="page" sandbox="" title="${esc(st.name)} の画面" srcdoc="${esc(page)}"></iframe>` : ''}
      ${st.response ? `<details><summary>応答のソース</summary><pre>${esc(st.response)}</pre></details>` : ''}</section>`;
  }).join('');
  const html = `<!doctype html><html lang="ja"><head><meta charset="utf-8"><title>実行結果 ${esc(scenario.name)}</title><style>${css}</style></head>
    <body><main><h1>実行した結果</h1><p>${esc(scenario.name)}　${esc(scenario.baseUrl)}　${esc(now.toLocaleString('ja-JP'))}${r.rowCount ? `　CSV の${r.row + 1}行目` : ''}</p>
    ${data ? `<section><h2>使ったデータ</h2><pre>${esc(data)}</pre></section>` : ''}${steps}</main></body></html>`;
  const link = document.createElement('a');
  link.href = URL.createObjectURL(new Blob([html], {type: 'text/html'}));
  const stamp = [now.getFullYear(), now.getMonth() + 1, now.getDate(), now.getHours(), now.getMinutes(), now.getSeconds()]
    .map(n => String(n).padStart(2, '0')).join('');
  link.download = `gangi-preview-${stamp}.html`;
  link.click();
  setTimeout(() => URL.revokeObjectURL(link.href), 10000);
}

/* 登録したシナリオを、CSV の行を選んで確かめる */
async function preview(id) {
  const s = (await api('/scenarios')).find(x => x.id === id);
  if (!s) { location.hash = 'scenarios'; return; }
  let current = null;
  const data = {open: false, scroll: 0};
  // 上から順に実行した結果。行を切り替えても残す
  const all = {results: [], total: 0, running: false, stop: false};
  const drawAll = () => {
    const dialog = $('allDialog');
    if (!dialog || !$('pv')) return;
    for (const id of ['run', 'runAll', 'watch']) if ($(id)) $(id).disabled = all.running;
    view.querySelectorAll('.rows .pick').forEach(b => b.disabled = all.running);
    if ($('showAll')) {
      $('showAll').hidden = !all.total;
      $('showAll').onclick = () => dialog.showModal();
    }
    if (!all.total) return;
    const failed = all.results.filter(x => !x.ok).length;
    const scrolled = dialog.querySelector('.allResults')?.scrollTop || 0;
    dialog.innerHTML = `<h2>上から順に実行した結果</h2>
      <p><strong>${all.running ? '実行中' : '実行しました'}：${all.results.length} / ${all.total}行</strong>
        　成功 ${all.results.length - failed}　失敗 <span class="${failed ? 'ng' : ''}">${failed}</span></p>
      <p class="muted">行を押すと、その行の内容を表示します。</p>
      <div class="allResults">${table(['行', '結果', 'ステップごとの応答'], all.results.map((x, i) => [
        x.data ? `<button type="button" class="pick" data-result="${i}">${x.row + 1}行目</button>` : `${x.row + 1}行目`,
        resultBadge(x.ok, x.error), x.steps]))}</div>
      <div class="actions">${all.running ? '<button type="button" id="stopAll">中止</button>' : ''}<button type="button" id="closeAll">閉じる</button></div>`;
    // 行が増える間は、最新の行が見えるようにする
    const list = dialog.querySelector('.allResults');
    list.scrollTop = all.running ? list.scrollHeight : scrolled;
    if ($('stopAll')) $('stopAll').onclick = () => { all.stop = true; $('stopAll').disabled = true; };
    $('closeAll').onclick = () => dialog.close();
    dialog.querySelectorAll('[data-result]').forEach(button => {
      const open = () => {
        dialog.close();
        draw(all.results[button.dataset.result].data);
        $('result').scrollIntoView();
      };
      button.closest('tr').onclick = open;
    });
  };
  const runAll = async count => {
    // 対象に送りすぎないように、1回に実行する行数を限る
    const total = Math.min(count, 100);
    if (!confirm(`${s.baseUrl} に、CSV の1行目から${total}行目までを順に実際に送ります。注文などの操作は${total}回実行されます。よろしいですか？`)) return;
    Object.assign(all, {results: [], total, running: true, stop: false});
    drawAll();
    $('allDialog').showModal();
    try {
      // 別の画面に移ったら止める
      for (let row = 0; row < total && !all.stop && location.hash === '#preview/' + id; row++) {
        try {
          const data = await api(`/scenarios/${id}/preview`, {method: 'POST', body: {row, send: true}});
          const bad = data.steps.find(x => !x.ok);
          all.results.push({row, ok: !bad, error: bad ? `${bad.name}：${bad.error}` : '',
            steps: data.steps.map(x => `${statusBadge(x.status)}（${x.ms} ms）`).join(' → '), data});
        } catch (e) {
          all.results.push({row, ok: false, error: e.message, steps: '—', data: null});
        }
        drawAll();
      }
    } finally {
      all.running = false;
      drawAll();
    }
  };
  const show = async (row, send) => draw(await api(`/scenarios/${id}/preview`, {method: 'POST', body: {row, send}}));
  const draw = r => {
    if (!$('pv')) return;
    current = r;
    const headers = h => Object.entries(h).map(([k, v]) => `${k}: ${v}`).join('\n');
    const block = (label, text) => text ? `<div class="muted">${label}</div><pre>${esc(text)}</pre>` : '';
    $('pv').innerHTML = `
      ${r.rowCount ? `<section><details class="data" ${data.open ? 'open' : ''}><summary><h2>テストデータ（全${r.rowCount}行${r.rowCount > r.rows.length ? `、先頭${r.rows.length}行を表示` : ''}）</h2></summary>
        <p class="muted">行を選ぶと、下の「シナリオプレビュー」が切り替わります。</p>
        <div class="rows">${table(['行', 'データ'], r.rows.map((values, i) => [
          `<button type="button" class="pick" data-row="${i}" ${i === r.row ? 'aria-current="true"' : ''}>${i + 1}行目</button>`,
          r.columns.map((name, n) => `${esc(name)}=${esc(values[n])}`).join('、')]))}</div></details></section>`
        : '<section><p class="muted">CSV は登録されていません。</p></section>'}
      <section id="result"><h2>${r.replayed ? '画面で実行した結果' : r.sent ? '実行した結果' : 'シナリオプレビュー'}${r.rowCount ? `（${r.row + 1}行目）` : ''}</h2>
        ${r.sent ? '' : '<p class="muted">まだ送っていません。応答から取り出す値と Cookie は、実行するまで分かりません。</p>'}
        ${r.replayed ? '<p class="muted">ポップアップのブラウザが送った内容と応答です。応答時間はブラウザで測った値です。</p>' : ''}
        <div class="actions"><button class="primary" id="watch">${r.rowCount ? 'この行を画面で実行' : '画面で実行'}</button><button id="run">${r.rowCount ? 'この行で実行' : '1人で実行'}</button>${r.rowCount > 1 ? '<button id="runAll">上から順に実行</button>' : ''}<button id="showAll" hidden>上から順に実行した結果</button>${r.sent ? '<button id="save">結果を保存</button><button id="back">シナリオプレビューに戻る</button>' : ''}</div>
        ${r.sent ? '<p class="muted">保存したファイルには、入力した値と応答がそのまま入ります。共有する前に中身を確認してください。</p>' : ''}
        ${r.steps.map((st, i) => `<details open><summary>${esc(st.name)}　${st.ok == null ? '' : resultBadge(st.ok, st.error)}
          ${st.status ? `${statusBadge(st.status, 'HTTP ' + st.status)} <span class="muted">${st.ms} ms</span>` : ''}</summary>
          <pre>${esc(st.method)} ${esc(st.url)}</pre>${block('ヘッダー', headers(st.headers))}${block('送信内容', st.body)}${st.page ? `<div class="muted">画面</div><iframe class="page" sandbox="" data-page="${i}" title="${esc(st.name)} の画面"></iframe>
            <details><summary class="muted">応答のソース</summary><pre>${esc(st.response)}</pre></details>` : block('応答', st.response)}</details>`).join('')}
        ${r.sent && !r.actions && r.steps.length < s.steps.length ? '<p class="muted">失敗したステップより後は実行していません。</p>' : ''}</section>`;
    view.querySelectorAll('[data-page]').forEach(f => {
      const i = Number(f.dataset.page), st = r.steps[i], shown = filled(st.page, st.url, r.steps.slice(i + 1));
      f.srcdoc = framed(shown || st.page, st.url);
      if (shown) f.insertAdjacentHTML('beforebegin', '<div class="muted">入力欄には、次に送る値を入れて表示しています。</div>');
    });
    // 行を選ぶと描き直すので、開閉とスクロールの位置を引き継ぐ
    const details = view.querySelector('details.data'), list = view.querySelector('.rows');
    if (details) {
      details.ontoggle = () => { data.open = details.open; if (details.open) list.scrollTop = data.scroll; };
      list.onscroll = () => data.scroll = list.scrollTop;
      list.scrollTop = data.scroll;
    }
    view.querySelectorAll('.rows .pick').forEach(button => {
      button.onclick = guard(async () => {
        await show(Number(button.dataset.row), false);
        view.querySelector('.rows [aria-current]')?.focus({preventScroll: true});
      });
      // 行のどこを押しても選べるようにする
      button.closest('tr').onclick = e => { if (!e.target.closest('button')) button.click(); };
    });
    $('watch').onclick = guard(async () => {
      if (!(await api('/record')).available) throw new Error('記録用ブラウザ（recorder コンテナ）に接続できないため、画面での実行は使えません');
      // ボタンを押した印。開いた画面は、これがあれば「開始」を押さずに始める
      localStorage.setItem('gangi.replay', JSON.stringify({id, row: r.row, at: Date.now()}));
      if (!window.open(`replay.html?id=${id}&row=${r.row}`, 'gangi-replay', 'width=1320,height=940')) throw new Error('ポップアップが止められました。このサイトのポップアップを許可してください');
    });
    $('run').onclick = guard(async () => {
      if (!confirm(`${s.baseUrl} に実際に送ります。注文などの操作は実行されます。よろしいですか？`)) return;
      $('run').disabled = true;
      try { await show(r.row, true); } finally { if ($('run')) $('run').disabled = false; }
    });
    if ($('runAll')) $('runAll').onclick = guard(async () => runAll(r.rowCount));
    drawAll();
    if ($('save')) $('save').onclick = guard(async () => savePreview(s, r));
    if ($('back')) $('back').onclick = guard(async () => show(r.row, false));
  };
  view.innerHTML = `<div><h1>シナリオのプレビュー</h1><div>${esc(s.name)}　<span class="muted">${esc(s.baseUrl)}</span></div></div>
    <div class="actions" style="margin:0"><a class="button" href="#scenarios">一覧に戻る</a><a class="button" href="#edit/${id}">${icon('edit')}編集</a><button type="button" id="export">書き出し</button></div>
    <div id="pv"></div><dialog id="allDialog" aria-label="上から順に実行した結果"></dialog>`;
  // ポップアップ（画面で実行）から呼ばれる。別のシナリオに移っていたら反映しない
  window.showReplayed = (scenario, row, steps, actions) => {
    if (scenario !== id || !current || !$('pv') || location.hash !== '#preview/' + id) return false;
    draw({...current, row, sent: true, replayed: true, actions, steps});
    $('result').scrollIntoView();
    return true;
  };
  $('export').onclick = () => exportScenario(s);
  await show(0, false);
}

/** パスワードの列のうち、値が入っていない行があるもの */
function emptyPasswords(csv) {
  const split = line => line.match(/("(?:[^"]|"")*"|[^,]*)(,|$)/g).slice(0, -1).map(c => c.replace(/,$/, '').replace(/^"|"$/g, '').trim());
  const lines = csv.replace(/\r/g, '').split('\n').filter(l => l.trim());
  if (!lines.length) return [];
  const rows = lines.slice(1).map(split);
  return split(lines[0]).filter((name, i) => /passw|pwd/i.test(name) && (!rows.length || rows.some(r => !r[i])));
}

async function edit(id) {
  const s = (await api('/scenarios')).find(x => x.id === id);
  if (!s) { location.hash = 'scenarios'; return; }
  const candidates = await api(`/scenarios/${id}/candidates`);
  // 画面で入力した値。引き継ぎの候補に出るものと、差し込み済みのものは除く
  const typed = inputFields(s.steps, [...(s.csv.split('\n')[0] || '').split(',').map(n => n.trim().replace(/^"|"$/g, '')),
    ...s.steps.flatMap(st => (st.extracts || []).map(e => e.name)), ...candidates.map(c => c.name)])
    .filter(f => !candidates.some(c => c.raw === f.value || c.value === f.value));
  const headerText = h => Object.entries(h || {}).map(([k, v]) => k + ': ' + v).join('\n');
  const extractText = list => (list || []).map(e => `${e.name} ${e.type} ${e.expr}`).join('\n');
  const field = (label, cls, value) => `<div><label>${label}<input class="${cls}" value="${esc(value)}"></label></div>`;
  const area = (label, cls, value, rows) => `<label>${label}<textarea class="${cls}" rows="${rows}">${esc(value)}</textarea></label>`;
  // データ到達の確認：このステップで送ったデータが、利用側の API に現れるまでを測る
  const arrivalHtml = a => `<details class="arrival mesh" ${a ? 'open' : ''}><summary>データ到達の確認（任意）</summary>
    <p class="muted">このステップが成功したあと、下の URL を問い合わせて、データが現れるまでの時間を測ります。URL を空にすると確認しません。</p>
    <div class="stepRow arrivalTo">${field('データプロダクト名', 'aProduct', a?.product || '')}${field('確認する URL（パス、または登録ドメインのURL）', 'aUrl', a?.url || '')}${field('含まれていれば到着とする文字', 'aExpect', a?.expectText || '')}</div>
    <div class="stepRow arrivalSlo">${field('到達時間の基準（秒以内。テストの p90 / p95 で判定）', 'aSlo', a?.sloSeconds ?? 5)}${field('欠落の基準（%以内）', 'aLost', a?.maxLostPercent ?? 0)}${field('待つ時間の上限（秒）', 'aTimeout', a?.timeoutSeconds ?? 30)}
      <label class="check"><input type="checkbox" class="aDup" ${a?.noDuplicates ? 'checked' : ''}>重複を不合格にする</label></div>
    ${area('途中の地点（任意。1行に「地点名 URL 含まれる文字」、通る順）', 'aHops', (a?.hops || []).map(h => `${h.name} ${h.url} ${h.expectText || ''}`.trim()).join('\n'), 2)}
    <div class="stepRow arrivalSchema">${field('契約のスキーマの URL（任意。Avro か JSON Schema）', 'aSchema', a?.schemaUrl || '')}${field('応答の中でレコードがある場所（例 data.0、空欄は全体）', 'aRoot', a?.schemaRoot || '')}</div>
    ${area('問い合わせのヘッダー（1行に「名前: 値」）', 'aHeaders', headerText(a?.headers), 2)}
    <p class="muted stepNote">\${id} のように、このステップで取り出した値を URL と文字に差し込めます。重複は、応答の中に文字が2回以上あるかで調べます。</p>
    <div class="pick"></div></details>`;
  const stepHtml = (st, open) => `<details ${open ? 'open' : ''}><summary>${esc(st.name)}　<span class="muted">${esc(st.method)} ${esc(st.path)}</span></summary>
    <div class="stepRow who">${field('名前', 'sName', st.name)}${field('メソッド', 'sMethod', st.method)}${field('パス', 'sPath', st.path)}</div>
    <div class="stepRow check5">${field('成功とするステータス', 'sStatus', st.expectStatus)}${field('応答に含む文字', 'sText', st.expectText)}
    ${field('目標の応答時間（秒）', 'sGoal', st.goalSeconds ?? '')}${field('シンキング時間 最小（秒）', 'sMin', st.thinkMinMs / 1000)}${field('シンキング時間 最大（秒）', 'sMax', st.thinkMaxMs / 1000)}</div>
    <p class="muted stepNote">目標の応答時間は、空欄なら全体の目標を使います。</p>
    ${area('ヘッダー（1行に「名前: 値」）', 'sHeaders', headerText(st.headers), 3)}
    ${area('送信内容', 'sBody', st.body || '', 4)}
    ${area('取り出す値（1行に「名前 regex|json|header 式」）', 'sExtract', extractText(st.extracts), 2)}
    ${arrivalHtml(st.arrival)}
    <div class="actions"><button type="button" class="toArrival mesh">到達の確認にする</button><button type="button" class="remove">このステップを削除</button></div></details>`;
  view.innerHTML = `<div><h1>シナリオの編集</h1><div class="muted">\${名前} で、CSVの列・取り出した値・\${uuid}・\${secret.名前}（環境変数 GANGI_SECRET_名前）を差し込めます。</div></div>
  <section><div class="grid"><div><label for="nm">シナリオ名</label><input id="nm" value="${esc(s.name)}"></div>
    <div><label for="bu">対象URL</label><input id="bu" value="${esc(s.baseUrl)}"></div></div></section>
  <section><h2>ステップ</h2><div id="steps">${s.steps.map((st, i) => stepHtml(st, i === 0)).join('')}</div>
    <button type="button" id="add">ステップを追加</button>
    <div class="goals">シンキング時間を反映する：最小<input id="thinkMin" type="number" min="0" step="0.1" value="1">秒
      最大<input id="thinkMax" type="number" min="0" step="0.1" value="3">秒 <button type="button" id="setThink">反映</button>
      <span id="thinkNote" class="muted" role="status"></span></div></section>
  ${candidates.length || typed.length ? `<section><h2>入力値を反映</h2>
    <p class="muted">記録した値のうち、毎回変わりそうなものと、画面で入力したものです。「反映」を押すと、前の応答から取り出す値は取り出す設定と差し込みを、入力した値は CSV の列と差し込みを書き加えます。確認してから保存してください。</p>
    <div id="cands"></div><div class="actions"><button type="button" id="applyAll">反映</button></div></section>` : ''}
  <section><h2>テストデータ（CSV、1行目が項目名）</h2><div class="alert" id="pwNote" role="status" hidden></div><textarea id="csv" rows="4" aria-label="CSV">${esc(s.csv)}</textarea>
    <div class="muted">仮想ユーザーごとに別の行を割り当てます。</div>
    <div class="actions"><button type="button" id="mkCsv">CSV のひな形を作る</button></div><div id="fields"></div>
    <div class="actions"><button class="primary" id="save">保存</button><button id="try">保存して1人で試す</button><button id="toPreview">保存してプレビュー</button></div>
    <div id="trial"></div></section><dialog id="arrDialog" class="wide" aria-label="データ到達の確認を設定する"></dialog>`;
  // 注文番号などを使う後の通信から、その値を取り出したステップの「データ到達の確認」を作る
  // 結果のページ（移り先の URL）から押したとき。注文番号の取り出しと確認先を、入力欄で確かめてから入れる
  const arrivalFromPage = async (box, source) => {
    if (!confirm('注文番号を調べるため、このシナリオを1人で1回実行します。注文などの操作は実際に送ります。よろしいですか？')) return;
    await api(`/scenarios/${id}`, {method: 'PUT', body: collect()});
    const index = [...$('steps').children].indexOf(box);
    const result = await api(`/scenarios/${id}/preview`, {method: 'POST', body: {row: 0, send: true, awaitStep: index}});
    const step = result.steps[index];
    if (!step?.response) throw new Error(`応答を取得できません${result.steps.at(-1)?.error ? '：' + result.steps.at(-1).error : ''}`);
    const url = new URL(step.url);
    const segments = url.pathname.split('/').filter(Boolean);
    const found = [...url.searchParams].map(([key, value]) => ({key, value,
      pattern: `[?&]${key.replace(/[^A-Za-z0-9_-]/g, '.')}=([^&#]+)`}));
    if (/\d/.test(segments.at(-1) || '')) found.push({key: '', value: segments.at(-1), pattern: '/([^/?#]+)(?:[?#]|$)'});
    const resource = (segments.filter(x => !found.some(f => f.value === x)).pop() || 'data').replace(/[^A-Za-z0-9_-]/g, '');
    // 名前が Id で終わる値（orderId、user_id、id）を、応答から集める
    const idName = key => /(^id$|_id$|[a-z0-9]I[dD]$)/.test(key);
    const inBody = [...step.response.matchAll(/"([A-Za-z0-9_]+)"\s*:\s*("?)([^"{}\[\],<\s]+)\2/g)]
      .filter(m => idName(m[1])).map(m => ({key: m[1], value: m[3], quoted: m[2]}));
    // 移り先の URL の値は、注文した時から測れる。それ以外は、このステップの応答から取り出す
    const choices = found.filter(f => f.value).map(f => ({...f, from: 'location',
      name: inBody.find(b => b.value === f.value)?.key || (idName(f.key) && f.key !== 'id' ? f.key : resource.replace(/s$/, '') + 'Id')}));
    for (const b of inBody) {
      if (!choices.some(c => c.value === b.value || c.name === b.key)) {
        choices.push({name: b.key, value: b.value, from: 'body', pattern: `"${b.key}"\\s*:\\s*${b.quoted}([^",}<\\s]+)`});
      }
    }
    if (!choices.length) throw new Error('移り先の URL にも応答にも、番号が見つかりません。確認する URL を手で入力してください');
    const taken = [...$('steps').querySelectorAll('.sExtract')].flatMap(t => t.value.split('\n').map(l => l.trim().split(/\s+/)[0]))
      .concat(($('csv').value.split('\n')[0] || '').split(',').map(n => n.trim()));
    for (const c of choices) {
      const base = c.name;
      for (let i = 2; taken.includes(c.name); i++) c.name = base + i;
    }
    // 番号を含むリンクがあれば、状況を返す API などの候補にする
    const links = [...new DOMParser().parseFromString(step.response, 'text/html').querySelectorAll('a[href]')]
      .map(a => a.getAttribute('href')).filter(h => h.startsWith('/'));
    const first = Math.max(0, choices.findIndex(c => step.response.includes(c.value)));
    const dialog = $('arrDialog');
    dialog.innerHTML = `<h2>データ到達の確認を設定する</h2>
      <label for="adKey">取り出す値</label><select id="adKey">${choices.map((c, i) => `<option value="${i}" ${i === first ? 'selected' : ''}>${esc(c.name)} = ${esc(c.value)}（${c.from === 'location' ? '移り先の URL' : 'このページの応答'}）</option>`).join('')}</select>
      <p class="muted" id="adFrom"></p>
      <label for="adProduct">データプロダクト名</label><input id="adProduct" value="${esc(resource.replace(/s?$/, 's'))}">
      <label for="adUrl">確認する URL</label><input id="adUrl">
      <p class="muted" id="adUrlNote"></p>
      <label for="adText">含まれていれば到着とする文字</label><input id="adText">
      <p class="muted">下の応答の文字を選ぶと、上の欄に入ります。空欄なら、応答が成功（2xx）した時点で到着とします。</p>
      <pre class="response" style="max-height:14em;overflow:auto;white-space:pre-wrap"></pre>
      <div class="actions"><button type="button" class="primary" id="adSet">設定する</button><button type="button" id="adCancel">キャンセル</button></div>`;
    const chosen = () => choices[$('adKey').value];
    const show = () => {
      const c = chosen(), fill = text => text.split(c.value).join('${' + c.name + '}');
      const link = links.find(h => h.includes(c.value));
      $('adFrom').textContent = c.from === 'location' ? `注文したステップの移り先の URL から取り出します：${c.name} header location ${c.pattern}`
        : `このステップの応答から取り出します。到達時間は、このステップを送った時から測ります：${c.name} regex ${c.pattern}`;
      $('adUrl').value = link ? fill(link) : fill(url.pathname + url.search);
      $('adUrlNote').textContent = (link ? '応答の中のリンクを入れました。' : '結果のページを入れています。')
        + `状況を返す API があれば、その URL に直してください（例：/api/orders/\${${c.name}}）。`;
    };
    $('adKey').onchange = show;
    show();
    const pre = dialog.querySelector('pre');
    pre.textContent = step.response;
    pre.onmouseup = () => {
      const text = String(window.getSelection()).trim();
      if (text) $('adText').value = text;
    };
    $('adCancel').onclick = () => dialog.close();
    $('adSet').onclick = () => {
      if (!$('adUrl').value.trim()) return;
      const c = chosen(), target = c.from === 'location' ? source : box;
      const extract = target.querySelector('.sExtract');
      extract.value = [extract.value.trim(), `${c.name} ${c.from === 'location' ? 'header location' : 'regex'} ${c.pattern}`].filter(Boolean).join('\n');
      const panel = target.querySelector('.arrival');
      target.open = panel.open = true;
      panel.querySelector('.aProduct').value = $('adProduct').value.trim() || 'data';
      panel.querySelector('.aUrl').value = $('adUrl').value.trim();
      panel.querySelector('.aExpect').value = $('adText').value;
      dialog.close();
      say('取り出しと到達の確認を入れました。「保存」で確定します');
      panel.scrollIntoView({block: 'center'});
    };
    dialog.showModal();
  };
  const toArrival = async box => {
    const boxes = [...$('steps').children], at = boxes.indexOf(box), path = box.querySelector('.sPath').value;
    const names = [...path.matchAll(/\$\{([^}]+)\}/g)].map(m => m[1]);
    const extracts = d => d.querySelector('.sExtract').value.split('\n').map(l => l.trim().split(/\s+/)[0]);
    const source = boxes.slice(0, at).find(d => extracts(d).some(n => names.includes(n)));
    if (!source) throw new Error('パスに、前のステップで取り出した値（${orderId} など）がありません。先に「入力値を反映」を押してください');
    // パス全体が移り先の URL のときは、そのままでは確認先にできないので、番号を取り出す
    const redirect = /^\$\{[^}]+\}$/.test(path) && source.querySelector('.sExtract').value.split('\n')
      .some(l => { const [n, type, header] = l.trim().split(/\s+/); return n === names[0] && type === 'header' && header?.toLowerCase() === 'location'; });
    if (redirect) return arrivalFromPage(box, source);
    const panel = source.querySelector('.arrival');
    source.open = panel.open = true;
    panel.querySelector('.aUrl').value = path;
    if (!panel.querySelector('.aProduct').value) {
      panel.querySelector('.aProduct').value = path.split('?')[0].split('/').filter(x => x && !x.includes('$')).pop() || 'data';
    }
    const pick = panel.querySelector('.pick');
    pick.innerHTML = `<p class="good">確認する URL を入れました。到着とする文字を入れてください。空欄なら、応答が成功（2xx）した時点で到着とします。</p>
      <div class="actions"><button type="button" class="showResponse">保存して1人で試し、応答を表示</button></div>`;
    pick.querySelector('.showResponse').onclick = guard(async () => {
      await api(`/scenarios/${id}`, {method: 'PUT', body: collect()});
      const index = [...$('steps').children].indexOf(box);
      const result = await api(`/scenarios/${id}/preview`, {method: 'POST', body: {row: 0, send: true, awaitStep: index}});
      const step = result.steps[index];
      if (!step?.response) throw new Error(`応答を取得できません${result.steps.at(-1)?.error ? '：' + result.steps.at(-1).error : ''}`);
      const arrived = step.status >= 200 && step.status < 300;
      pick.innerHTML = `${arrived ? '' : `<p class="ng">まだ届いていない可能性があります（HTTP ${esc(step.status ?? '—')}）。下の応答は、届く前の内容かもしれません。</p>`}<p class="muted">応答の中の、データが届いたことが分かる文字を選んでから、ボタンを押してください。</p>
        <pre class="response" style="max-height:16em;overflow:auto;white-space:pre-wrap"></pre>
        <div class="actions"><button type="button" class="useText">選んだ文字を使う</button></div>`;
      const pre = pick.querySelector('pre');
      pre.textContent = step.response;
      pick.querySelector('.useText').onclick = guard(async () => {
        const chosen = window.getSelection();
        const text = chosen.anchorNode && pre.contains(chosen.anchorNode) ? String(chosen).trim() : '';
        if (!text) throw new Error('上の応答の中で、文字を選んでください');
        panel.querySelector('.aExpect').value = text;
      });
    });
    panel.scrollIntoView({block: 'center'});
  };
  const bind = () => {
    view.querySelectorAll('.remove').forEach(b => b.onclick = () => b.closest('details').remove());
    view.querySelectorAll('.toArrival').forEach(b => b.onclick = guard(async () => await toArrival(b.closest('#steps > details'))));
  };
  bind();
  $('add').onclick = () => {
    $('steps').insertAdjacentHTML('beforeend', stepHtml({name: '新しいステップ', method: 'GET', path: '/', thinkMinMs: 1000, thinkMaxMs: 3000}, true));
    bind();
  };
  $('setThink').onclick = guard(async () => {
    const min = Number($('thinkMin').value), max = Number($('thinkMax').value);
    if (!(min >= 0 && max >= min)) throw new Error('シンキング時間は、最小が 0 以上、最大が最小以上にしてください');
    [...$('steps').children].forEach(d => {
      d.querySelector('.sMin').value = min;
      d.querySelector('.sMax').value = max;
    });
    $('thinkNote').textContent = `${$('steps').children.length}ステップに反映しました。「保存」で確定します。`;
  });
  const headerMap = text => Object.fromEntries(text.split('\n').filter(l => l.includes(':'))
    .map(l => [l.slice(0, l.indexOf(':')).trim(), l.slice(l.indexOf(':') + 1).trim()]));
  const collect = () => ({name: $('nm').value, baseUrl: $('bu').value, csv: $('csv').value,
    steps: [...$('steps').children].map(d => {
      const v = cls => d.querySelector('.' + cls).value;
      return {name: v('sName'), method: v('sMethod').trim().toUpperCase(), path: v('sPath'),
        expectStatus: v('sStatus'), expectText: v('sText'), goalSeconds: Number(v('sGoal')) > 0 ? Number(v('sGoal')) : null,
        thinkMinMs: Math.round(Number(v('sMin')) * 1000), thinkMaxMs: Math.round(Number(v('sMax')) * 1000),
        headers: headerMap(v('sHeaders')),
        arrival: v('aUrl').trim() ? {product: v('aProduct').trim(), url: v('aUrl').trim(), expectText: v('aExpect'),
          headers: headerMap(v('aHeaders')), sloSeconds: Number(v('aSlo')), maxLostPercent: Number(v('aLost')),
          timeoutSeconds: Number(v('aTimeout')), noDuplicates: d.querySelector('.aDup').checked,
          schemaUrl: v('aSchema').trim(), schemaRoot: v('aRoot').trim(),
          hops: v('aHops').split('\n').map(l => l.trim()).filter(Boolean).map(l => {
            const [name, url, ...text] = l.split(/\s+/);
            return {name, url: url || '', expectText: text.join(' ')};
          })} : null,
        body: v('sBody') || null,
        extracts: v('sExtract').split('\n').map(l => l.trim()).filter(Boolean).map(l => {
          // 形式に合わない行は、黙って捨てずに知らせる
          const m = l.match(/^(\S+)\s+(\S+)\s+(.+)$/);
          if (!m) throw new Error(`取り出す値は「名前 regex|json|header 式」の形で入れてください: ${l}`);
          return {name: m[1], type: m[2], expr: m[3]};
        })};
    })});
  $('toPreview').onclick = guard(async () => {
    await api('/scenarios/' + id, {method: 'PUT', body: collect()});
    location.hash = 'preview/' + id;
  });
  // 入力した値と、画面のリストの選択肢を1つの表にする。同じ名前の項目は1行にまとめる
  $('mkCsv').onclick = guard(async () => {
    const current = collect();
    const extracted = current.steps.flatMap(st => st.extracts.map(e => e.name));
    const taken = [...($('csv').value.split('\n')[0] || '').split(','), ...extracted].map(n => n.trim().replace(/^"|"$/g, ''));
    const fields = inputFields(current.steps, taken);
    let lists = [], failed = '';
    $('fields').innerHTML = '<p class="muted">画面の選択肢を読んでいます…</p>';
    try { lists = await api(`/scenarios/${id}/choices`); } catch (e) { failed = e.message; }
    const rows = lists.map(list => {
      const same = fields.filter(f => f.key === list.name);
      return {key: list.name, column: same[0]?.name || list.name.replace(/[^A-Za-z0-9_.-]/g, '_'), fields: same, options: list.options};
    }).concat(fields.filter(f => !lists.some(l => l.name === f.key))
      .map(f => ({key: f.key, column: f.name, fields: [f], options: null})));
    const warning = failed ? `<p class="ng">画面の選択肢は読めませんでした：${esc(failed)}</p>` : '';
    if (!rows.length) { $('fields').innerHTML = warning + '<p class="muted">列にできる入力値が見つかりません。</p>'; return; }
    const carried = f => candidates.some(c => c.raw === f.value || c.value === f.value);
    const note = text => `<div class="muted">${text}</div>`;
    $('fields').innerHTML = warning + table(['使う', '列名', '入れる値', '送るステップ'], rows.map((r, i) => {
      const sensitive = r.fields.some(f => f.sensitive), filled = extracted.includes(r.column);
      const off = sensitive || filled || (!r.options && r.fields.some(carried));
      return [
        `<input type="checkbox" data-col="${i}" aria-label="${esc(r.column)} を使う" ${off ? '' : 'checked'}>`,
        esc(r.column),
        (r.options ? r.options.map((o, n) => `<label class="check"><input type="checkbox" data-option="${i}" value="${n}" checked>${esc(o.label)} <span class="muted">${esc(o.value)}</span></label>`).join('') + note('リストの選択肢')
          : esc(r.fields[0].value.slice(0, 60)))
          + (filled ? note('前の応答から取り出しています') : sensitive ? note('秘密の値かもしれません') : !r.options && r.fields.some(carried) ? note('「入力値を反映」の候補です') : ''),
        [...new Set(r.fields.flatMap(f => f.steps))].map(n => esc(current.steps[n].name)).join('<br>') || '—'];
    })) + '<p class="muted">選んだ値は ${列名} に置き換わります。CSV の行を増やすと、仮想ユーザーごとに違う値を送れます。</p><div class="actions"><button type="button" id="useCsv">選んだ値で作る</button></div>';
    $('useCsv').onclick = guard(async () => {
      const chosen = rows.map((r, i) => ({...r, used: view.querySelector(`[data-col="${i}"]`).checked,
        values: [...view.querySelectorAll(`[data-option="${i}"]:checked`)].map(c => r.options[Number(c.value)].value)}))
        .filter(r => r.used);
      if (!chosen.length) throw new Error('列にする値を選んでください');
      const empty = chosen.find(r => r.options && !r.values.length);
      if (empty) throw new Error(`${empty.column} の選択肢を選んでください`);
      const typed = chosen.filter(r => !r.options).flatMap(r => r.fields);
      const replaced = typed.concat(chosen.filter(r => r.options).flatMap(r => r.fields.map(f => ({...f, name: r.column}))));
      [...$('steps').children].forEach((d, i) => {
        const next = useColumns(collect().steps[i], replaced);
        d.querySelector('.sPath').value = next.path;
        let body = next.body || '';
        chosen.filter(r => r.options).forEach(r => body = bindField(body, r.key, r.column));
        d.querySelector('.sBody').value = body;
      });
      // 手入力の値を先に入れると、選択肢で増えた行にも同じ値が繰り返して入る
      if (typed.length) $('csv').value = addColumns($('csv').value, typed);
      chosen.filter(r => r.options).forEach(r => $('csv').value = fillColumn($('csv').value, r.column, r.values));
      $('fields').innerHTML = `<p class="muted">${chosen.length}列を作りました。内容を確認して「保存」を押してください。</p>`;
    });
  });
  // ステップ番号は記録した時点のもの。追加や削除をしてもずれないように、要素で覚えておく
  const boxes = [...$('steps').children];
  const applied = new Set();
  const pattern = raw => new RegExp('(?<![A-Za-z0-9])' + raw.replace(/[.*+?^${}()|[\]\\]/g, '\\$&') + '(?![A-Za-z0-9])', 'g');
  const apply = i => {
    const c = candidates[i];
    const target = boxes.slice(c.step).filter(d => d.isConnected);
    const from = c.source < 0 ? null : boxes[c.source];
    if (from && !from.isConnected) throw new Error('取り出し元のステップが削除されています');
    let count = 0;
    target.forEach(d => ['sPath', 'sBody', 'sHeaders'].forEach(cls => {
      const field = d.querySelector('.' + cls);
      field.value = field.value.replace(pattern(c.raw), () => { count++; return '${' + c.name + '}'; });
    }));
    if (!count) throw new Error('差し込む場所が見つかりません（すでに書き換えた可能性があります）');
    if (from) {
      const field = from.querySelector('.sExtract');
      field.value = (field.value.trim() ? field.value.trim() + '\n' : '') + `${c.name} ${c.type} ${c.expr}`;
    }
    applied.add(i);
  };
  // 入力した値は、CSV の列にして ${列名} に置き換える
  const columns = new Set();
  const useTyped = i => {
    const f = typed[i];
    let count = 0;
    [...$('steps').children].forEach((d, n) => {
      const step = collect().steps[n], next = useColumns(step, [f]);
      if (next.path === step.path && (next.body || '') === (step.body || '')) return;
      d.querySelector('.sPath').value = next.path;
      d.querySelector('.sBody').value = next.body || '';
      count++;
    });
    if (!count) throw new Error('差し込む場所が見つかりません（すでに書き換えた可能性があります）');
    $('csv').value = addColumns($('csv').value, [f]);
    columns.add(i);
  };
  const showCandidates = () => {
    if (!candidates.length && !typed.length) return;
    const short = v => v.length > 40 ? v.slice(0, 40) + '…' : v;
    $('cands').innerHTML = table(['値', '送るステップ', '取り出し元', '操作'], candidates.map((c, i) => [
      `<code>${esc(short(c.value))}</code>`, c.step + 1,
      c.source < 0 ? '毎回新しく作る（${uuid}）' : `ステップ${c.source + 1} の応答（${esc(c.type)}）`,
      applied.has(i) ? '✓ 反映済み' : `<a href="#" data-apply="${i}">反映</a>`])
      .concat(typed.map((f, i) => [`<code>${esc(short(f.value))}</code>`, f.steps.map(n => n + 1).join('、'),
        `画面で入力（CSV の列 ${esc(f.name)}）${f.sensitive ? '<div class="muted">秘密の値かもしれません</div>' : ''}`,
        columns.has(i) ? '✓ 反映済み' : `<a href="#" data-typed="${i}">反映</a>`])));
    $('cands').querySelectorAll('[data-typed]').forEach(a => a.onclick = guard(async e => {
      e.preventDefault();
      useTyped(Number(a.dataset.typed));
      showCandidates();
    }));
    $('cands').querySelectorAll('[data-apply]').forEach(a => a.onclick = guard(async e => {
      e.preventDefault();
      apply(Number(a.dataset.apply));
      showCandidates();
    }));
  };
  // すでに設定が書かれているものは、反映済みとして表示する
  candidates.forEach((c, i) => {
    if (s.steps.some(st => (st.path + (st.body || '') + Object.values(st.headers || {}).join()).includes('${' + c.name + '}'))) applied.add(i);
  });
  showCandidates();
  if ($('applyAll')) $('applyAll').onclick = guard(async () => {
    candidates.forEach((c, i) => { if (!applied.has(i)) apply(i); });
    // 秘密かもしれない値は、まとめては CSV に書き出さない
    typed.forEach((f, i) => { if (!columns.has(i) && !f.sensitive) useTyped(i); });
    showCandidates();
    const skipped = typed.filter((f, i) => !columns.has(i) && f.sensitive).map(f => f.name);
    passwordNote();
    if (skipped.length) say(`${skipped.join('、')} は反映していません。パスワードのような値は、CSV に自分で入力してください`);
    else if (!$('pwNote').hidden) say($('pwNote').textContent);
  });
  // パスワードの列に値が無い間は、入力を促し続ける
  const passwordNote = () => {
    const empty = emptyPasswords($('csv').value);
    $('pwNote').hidden = !empty.length;
    $('pwNote').textContent = empty.length ? `パスワードを入力してください。CSV の ${empty.join('、')} の列の下の行に入力して、保存します` : '';
  };
  $('csv').addEventListener('input', passwordNote);
  passwordNote();
  const save = () => api('/scenarios/' + id, {method: 'PUT', body: collect()});
  $('save').onclick = guard(async () => { await save(); say('保存しました'); });
  $('try').onclick = guard(async () => {
    await save();
    $('trial').textContent = '実行中…';
    try {
      const results = await api(`/scenarios/${id}/try`, {method: 'POST'});
      $('trial').innerHTML = table(['ステップ', '結果', '応答時間'], results.map(r =>
        [esc(r.step), resultBadge(r.ok, r.error), r.ms + ' ms']));
    } catch (e) { $('trial').textContent = ''; throw e; }
  });
}

/* ---- 監視Pod ---- */

async function pods() {
  const [clusters, targets, disks, trinos, products] = await Promise.all([api('/clusters'), api('/targets'), api('/disks'), api('/trino'), api('/products')]);
  view.innerHTML = `<div><h1>監視Pod</h1><div class="muted">テスト中に CPU、メモリ、ディスクを記録する対象を登録します</div></div>
  <div class="cols"><section><h2>対象を登録する</h2><div class="grid">
    <div><label for="cl">クラスタ</label><select id="cl">${clusters.map(c => `<option>${esc(c)}</option>`).join('')}</select></div>
    <div><label for="ns">プロジェクト</label><input id="ns"></div>
    <div><label for="kd">種類</label><select id="kd"><option>Deployment</option><option>StatefulSet</option><option value="label">ラベルで指定</option></select></div>
    <div><label for="nm">名前（ラベルは app=web の形）</label><input id="nm"></div>
    <div><label for="rl">役割</label><select id="rl">${Object.entries(roles).map(([k, v]) => `<option value="${k}">${v}</option>`).join('')}</select></div>
    <div><label for="mp">指標のポート（Quarkus）</label><input id="mp" type="number" min="1" max="65535" placeholder="空欄は取得しない"></div>
    <div><label for="mpath">指標のパス</label><input id="mpath" placeholder="/q/metrics"></div></div>
    <p class="muted">ポートを入れると、ヒープ・GC・スレッド・サーバーの応答時間も記録します。対象に quarkus-micrometer-registry-prometheus が必要です。監視用の権限に pods/proxy の get も必要です。</p>
    <div class="actions"><button id="check">接続を確認</button><button class="primary" id="register">登録する</button></div></section>
  <section><h2>見つかったPod</h2><div id="found" class="muted">「接続を確認」で表示します。</div>
    <p class="muted">Pod は作り直すと名前が変わるため、Deployment などの単位で登録します。増えた Pod も監視します。</p></section></div>
  <section><h2>登録済み</h2>${targets.length ? table(['対象', '役割', 'クラスタ / プロジェクト', '種類', '操作'], targets.map(t =>
    [esc(t.name), roles[t.role], `${esc(t.cluster)} / ${esc(t.namespace)}`, esc(t.kind), `<a href="#" data-del="${t.id}">削除</a>`]))
    : '<p class="muted">まだありません。</p>'}</section>
  <section><h2>ディスクの監視（Prometheus）</h2>
    <p class="muted">PVC の使用率と、Pod のディスク読み書き量を読みます。OpenShift では thanos-querier の URL を指定します。URL のホストは「ドメイン登録」が必要です。認証ヘッダーの秘密の値は <code>\${secret.名前}</code> で指定します。</p>
    <div class="grid cols3"><div><label for="dnm">表示名</label><input id="dnm"></div><div><label for="durl">Prometheus の URL</label><input id="durl" placeholder="http://localhost:8088"></div>
      <div><label for="dns">プロジェクト</label><input id="dns"></div><div><label for="dpvc">PVC名の一部</label><input id="dpvc" placeholder="空欄は全部"></div>
      <div><label for="dmax">使用率の上限（%）</label><input id="dmax" type="number" min="1" max="100" placeholder="空欄は判定しない"></div>
      <div><label for="dauth">認証ヘッダー</label><input id="dauth" placeholder="Bearer \${secret.prometheus}"></div></div>
    <div class="actions"><button type="button" id="dcheck">接続を確認</button><button type="button" class="primary" id="dadd">登録する</button><span id="dfound" class="muted" role="status"></span></div>
    ${disks.length ? table(['表示名', 'URL', 'プロジェクト / PVC', '上限', '操作'], disks.map(d => [esc(d.name), esc(d.url), `${esc(d.namespace)} / ${esc(d.claim || '全部')}`,
      d.maxUsedPercent == null ? '—' : d.maxUsedPercent + '%', `<a href="#" data-disk="${d.id}">削除</a>`])) : ''}</section>
  <section class="mesh"><h2>データプロダクトの評価（Trino）</h2>
    <p class="muted">負荷の間と後に、データプロダクトの表を読んで評価します。URL のホストは「ドメイン登録」が必要です。認証ヘッダーの秘密の値は <code>\${secret.名前}</code> で指定します。表の時刻は UTC とみなします。</p>
    <p class="muted">サイトごとに登録します。データプロダクトは、同じサイトの接続先で読みます（サイトが空欄の接続先は、登録の無いサイトに使います）。トークンの取得元を指定すると、Keycloak などから client credentials で取り直します。</p>
    <div class="grid cols3"><div><label for="tsite">サイト（例 A、空欄は共通）</label><input id="tsite"></div>
      <div><label for="turl">Trino の URL</label><input id="turl" placeholder="https://trino.example.com"></div>
      <div><label for="tuser">ユーザー名（認証する場合は空欄）</label><input id="tuser"></div>
      <div><label for="ttoken">トークンの取得元の URL</label><input id="ttoken" placeholder="https://keycloak.example.com/realms/sso/protocol/openid-connect/token"></div>
      <div><label for="tclient">クライアント ID</label><input id="tclient" autocomplete="off"></div>
      <div><label for="tsecret">クライアントの秘密（名前で指定）</label><input id="tsecret" placeholder="\${secret.trino_a}" autocomplete="off"></div>
      <div><label for="tauth">認証ヘッダー（固定の値を使う場合）</label><input id="tauth" placeholder="Bearer \${secret.trino}"></div></div>
    <div class="actions"><button type="button" id="tcheck">接続を確認</button><button type="button" class="primary" id="tsave">保存</button><span id="tfound" class="muted" role="status"></span></div>
    ${trinos.length ? table(['サイト', 'Trino の URL', '認証', '操作'], trinos.map((t, i) => [esc(t.site || '共通'), esc(t.url), t.tokenUrl ? 'トークンを自動取得' : t.authorization ? '認証ヘッダー' : 'なし',
      `<a href="#" data-tedit="${i}">編集</a>　<a href="#" data-tdel="${i}">削除</a>`])) : ''}
    <label for="pfile">定義ファイル（JSON）から登録する</label><input id="pfile" type="file" accept=".json,application/json">
    ${products.length ? table(['データプロダクト', '表', '遅れの基準', '操作'], products.map(p => [esc(p.name), esc(p.table), p.maxDelaySeconds + '秒', `<a href="#" data-product="${p.id}">削除</a>`])) : '<p class="muted">まだありません。</p>'}</section>`;
  const trinoFields = {tsite: 'site', turl: 'url', tuser: 'user', ttoken: 'tokenUrl', tclient: 'clientId', tsecret: 'clientSecret', tauth: 'authorization'};
  const trinoForm = () => Object.fromEntries(Object.entries(trinoFields).map(([id, key]) => [key, $(id).value.trim()]));
  view.querySelectorAll('[data-tedit]').forEach(a => a.onclick = e => {
    e.preventDefault();
    Object.entries(trinoFields).forEach(([id, key]) => { $(id).value = trinos[a.dataset.tedit][key]; });
  });
  view.querySelectorAll('[data-tdel]').forEach(a => a.onclick = guard(async e => {
    e.preventDefault();
    if (!confirm('この Trino の接続先を削除しますか？')) return;
    await api('/trino?site=' + encodeURIComponent(trinos[a.dataset.tdel].site), {method: 'DELETE'});
    await pods();
  }));
  $('tcheck').onclick = guard(async () => {
    $('tfound').textContent = '確認中…';
    try {
      await api('/trino/check', {method: 'POST', body: trinoForm()});
      $('tfound').textContent = '接続できました。';
    } catch (e) { $('tfound').textContent = ''; throw e; }
  });
  $('tsave').onclick = guard(async () => { await api('/trino', {method: 'PUT', body: trinoForm()}); await pods(); $('tfound').textContent = '保存しました。'; });
  $('pfile').onchange = guard(async () => {
    const file = $('pfile').files[0];
    if (!file) return;
    let body;
    try { body = JSON.parse(await file.text()); } catch { throw new Error('JSON として読めません'); }
    const r = await api('/products/import', {method: 'POST', body});
    await pods();
    $('tfound').textContent = `${r.added}件を登録しました。Trino の表でない ${r.skipped}件は対象外です。`;
  });
  view.querySelectorAll('[data-product]').forEach(a => a.onclick = guard(async e => {
    e.preventDefault();
    if (!confirm('このデータプロダクトの登録を削除しますか？')) return;
    await api('/products/' + a.dataset.product, {method: 'DELETE'});
    await pods();
  }));
  const diskForm = () => ({name: $('dnm').value.trim(), url: $('durl').value.trim(), namespace: $('dns').value.trim(), claim: $('dpvc').value.trim(),
    authorization: $('dauth').value.trim(), maxUsedPercent: $('dmax').value === '' ? null : Number($('dmax').value)});
  $('dcheck').onclick = guard(async () => {
    $('dfound').textContent = '確認中…';
    try {
      const n = await api('/disks/check', {method: 'POST', body: diskForm()});
      $('dfound').textContent = `PVC ${n.usage}件、読み込み ${n.read} Pod、書き込み ${n.write} Pod の値を読めました。`;
    } catch (e) { $('dfound').textContent = ''; throw e; }
  });
  $('dadd').onclick = guard(async () => { await api('/disks', {method: 'POST', body: diskForm()}); await pods(); });
  view.querySelectorAll('[data-disk]').forEach(a => a.onclick = guard(async e => {
    e.preventDefault();
    if (!confirm('このディスクの監視を削除しますか？')) return;
    await api('/disks/' + a.dataset.disk, {method: 'DELETE'});
    await pods();
  }));
  const form = () => ({cluster: $('cl').value, namespace: $('ns').value.trim(), kind: $('kd').value, name: $('nm').value.trim(), role: $('rl').value,
    metricsPort: $('mp').value === '' ? null : Number($('mp').value), metricsPath: $('mpath').value.trim()});
  const amount = (used, limit, unit) => `${used == null ? '—' : Math.round(used)} / ${limit == null ? '上限なし' : Math.round(limit)} ${unit}`;
  $('check').onclick = guard(async () => {
    $('found').textContent = '確認中…';
    try {
      const list = await api('/targets/check', {method: 'POST', body: form()});
      const jvm = form().metricsPort != null;
      $('found').innerHTML = list.length ? table(['Pod', '状態', 'CPU', 'メモリ', ...(jvm ? ['ヒープ', 'スレッド'] : [])], list.map(p =>
        [esc(p.name), esc(p.phase), amount(p.cpuMilli, p.cpuLimitMilli, 'm'), amount(p.memoryMiB, p.memoryLimitMiB, 'MiB'),
          ...(jvm ? p.jvm ? [amount(p.jvm.heapMiB, p.jvm.heapMaxMiB, 'MiB'), p.jvm.threads ?? '—'] : [`<span class="ng">${esc(p.jvmError || '取得できません')}</span>`, '—'] : [])])) : 'Pod がありません。';
    } catch (e) { $('found').textContent = ''; throw e; }
  });
  $('register').onclick = guard(async () => { await api('/targets', {method: 'POST', body: form()}); await pods(); });
  view.querySelectorAll('[data-del]').forEach(a => a.onclick = guard(async e => {
    e.preventDefault();
    if (!confirm('この監視対象を削除しますか？')) return;
    await api('/targets/' + a.dataset.del, {method: 'DELETE'});
    await pods();
  }));
}

/* ---- 定期実行 ---- */
const WEEK = ['月', '火', '水', '木', '金', '土', '日'];

/* 最後の実行の結果。前回より悪化した項目があれば数を添える */
async function lastResult(s) {
  if (!s.lastRunId) return '—';
  const key = encodeURIComponent(s.lastRunId);
  const r = await api('/reports/' + key).catch(() => null);
  if (!r) return '実行中、または結果がありません';
  const baselines = await api(`/reports/${key}/baselines`);
  const base = baselines.length ? await api('/reports/' + encodeURIComponent(baselines[0].id)) : null;
  const worse = base ? changes(r, base).filter(c => c.state === 'worse').length : 0;
  return `<a href="#report/${r.id}">${r.passed ? '<span class="good">✓ 合格</span>' : '<span class="bad">✕ 不合格</span>'}（最大 ${r.config.maxUsers}人）</a>`
    + (worse ? `　<span class="bad">▼ 悪化 ${worse}件</span>` : '');
}

async function schedules(reportId) {
  const list = await api('/schedules');
  const results = await Promise.all(list.map(lastResult));
  const base = reportId ? await api('/reports/' + encodeURIComponent(reportId)) : null;
  const zone = Intl.DateTimeFormat().resolvedOptions().timeZone;
  view.innerHTML = `<div><h1>定期実行</h1><div class="muted">レポートと同じ条件で、決めた曜日と時刻に試験を実行します。Gangi Performance Suite が起動している間だけ動き、止まっていた時間の分は実行しません。</div></div>
  ${base ? `<section><h2>「${esc(base.scenarioName)}」を定期実行にする</h2>
    <p class="muted">対象: ${esc(base.baseUrl)}　${base.config.startUsers}人から${base.config.maxUsers}人まで、${base.config.stepSeconds}秒ごと</p>
    <label>曜日</label><div class="days">${WEEK.map((d, i) => `<label class="check"><input type="checkbox" name="day" value="${i + 1}" ${i < 5 ? 'checked' : ''}>${d}</label>`).join('')}</div>
    <label for="at">時刻（${esc(zone)}）</label><input id="at" type="time" value="02:00" style="max-width:160px">
    <label class="check"><input type="checkbox" id="ok">この対象に、人が見ていない時間でも自動で負荷をかけてよいことを確認しました（注文などの操作は実際に実行されます）</label>
    <div class="actions"><button class="primary" id="add">登録</button></div></section>`
    : '<p class="muted">追加するには、レポートの画面で「定期実行にする」を押します。</p>'}
  <section><h2>登録済み</h2>${list.length ? table(['シナリオ', '曜日・時刻', '状態', '最後に時刻が来たとき', '最後の結果', '操作'], list.map((s, i) => [
    esc(s.scenarioName), s.days.map(d => WEEK[d - 1]).join('') + ' ' + esc(s.time) + `<div class="muted">${esc(s.zone)}</div>`,
    s.enabled ? '有効' : '停止中', esc((s.lastMessage || '—').replace('T', ' ')), results[i],
    `<a href="#" data-toggle="${s.id}">${s.enabled ? '停止' : '再開'}</a>　<a href="#" data-del="${s.id}">削除</a>`]))
    : '<p class="muted">まだありません。</p>'}</section>`;
  if ($('add')) {
    $('add').onclick = guard(async () => {
      await api('/schedules', {method: 'POST', body: {reportId, time: $('at').value, zone, consent: $('ok').checked,
        days: [...view.querySelectorAll('[name=day]:checked')].map(c => Number(c.value))}});
      location.hash = 'schedules';
    });
  }
  view.querySelectorAll('[data-toggle]').forEach(a => a.onclick = guard(async e => {
    e.preventDefault();
    const s = list.find(x => x.id === a.dataset.toggle);
    await api(`/schedules/${s.id}/enabled`, {method: 'PUT', body: {enabled: !s.enabled}});
    await schedules(reportId);
  }));
  view.querySelectorAll('[data-del]').forEach(a => a.onclick = guard(async e => {
    e.preventDefault();
    if (!confirm('この定期実行を削除しますか？')) return;
    await api('/schedules/' + a.dataset.del, {method: 'DELETE'});
    await schedules(reportId);
  }));
}

/* ---- 設定 ---- */
async function settings() {
  const [list, ai, ...saved] = await Promise.all(['/clusters/registered', '/ai', '/hosts', '/scenarios', '/targets', '/disks', '/reports', '/schedules', '/products'].map(p => api(p)));
  const [hosts, scenarioList, targets, disks, reportList, scheduleList, products] = saved;
  view.innerHTML = `<div><h1>設定</h1><div class="muted">Pod を監視するクラスタを登録します。対象のドメインは<a href="#domains">ドメイン登録</a>で登録します。</div></div>
  <div><h2 style="margin:0 0 4px">監視するクラスタ</h2><div class="muted">このアプリが動くクラスタは登録不要です。</div></div>
  <div class="cols"><section><h2>OpenShift クラスタを登録する</h2>
    <label for="cn">クラスタ名（英数字と -）</label><input id="cn" autocomplete="off">
    <label for="cu">API の URL</label><input id="cu" placeholder="https://api.example.com:6443" autocomplete="off">
    <label for="ct">トークン</label><input id="ct" type="password" autocomplete="new-password">
    <label for="cc">CA 証明書（独自の認証局を使うクラスタの場合）</label><textarea id="cc" rows="5" placeholder="-----BEGIN CERTIFICATE-----"></textarea>
    <p class="muted">同じ名前で保存すると上書きします。URL が同じなら、トークンと CA は空欄のままで前の値を使います。
    保存したトークンは画面に表示しません。</p>
    <div class="actions"><button class="primary" id="save">保存</button></div></section>
  <section><h2>値の取り出し方</h2>
    <p>監視されるクラスタに <code>deploy/external-monitor.yaml</code> を適用してから、そのクラスタに向けた <code>oc</code> で実行します。結果はクリップボードに入ります（macOS）。</p>
    <p class="muted">API の URL</p><code>oc whoami --show-server | pbcopy</code>
    <p class="muted">トークン（30日間有効）</p><code>oc create token gangi-monitor -n quarkusdroneshop-demo --duration=720h | pbcopy</code>
    <p class="muted">CA 証明書</p><code>oc get configmap kube-root-ca.crt -n quarkusdroneshop-demo -o jsonpath='{.data.ca\\.crt}' | pbcopy</code></section></div>
  <section><h2>登録済み</h2><label for="cp">接続確認に使うプロジェクト</label><input id="cp" value="quarkusdroneshop-demo" style="max-width:320px">
    ${list.length ? table(['名前', 'API の URL', 'CA', 'トークンの期限', '操作'], list.map(c => [esc(c.name), esc(c.url), c.hasCa ? 'あり' : 'なし',
      c.expiresAt ? (new Date(c.expiresAt) < new Date() ? '<span class="ng">期限切れ</span> ' : '') + esc(new Date(c.expiresAt).toLocaleString('ja-JP')) : '不明',
      `<a href="#" data-check="${esc(c.name)}">接続確認</a>　<a href="#" data-del="${esc(c.name)}">削除</a>`]))
      : '<p class="muted">まだありません。</p>'}<div id="checked" role="status"></div></section>
  <section><h2>AI評価の接続先</h2>
    <p class="muted">レポートの評価に使う LLM を登録します。OpenAI 互換の URL は /v1 まで入れます。認証ヘッダーは、不要なら空欄です。URL を空にして保存すると解除します。</p>
    <div class="grid oneRow"><div><label for="aiProvider">種類</label><select id="aiProvider"><option value="openai">OpenAI 互換 API</option><option value="claude" ${ai.provider === 'claude' ? 'selected' : ''}>Claude（Anthropic の API）</option></select></div>
      <div><label for="aiUrl">URL</label><input id="aiUrl" value="${esc(ai.url)}" placeholder="https://qwen4.example.com/v1"></div>
      <div><label for="aiModel">モデル名</label><input id="aiModel" value="${esc(ai.model || 'qwen4-35b-a3b')}"></div>
      <div><label for="aiAuth">認証ヘッダー</label><input id="aiAuth" value="${esc(ai.authorization)}" placeholder="Bearer \${secret.qwen}"></div>
      ${ai.canSaveKey ? `<div><label for="aiKey">API キー</label><input id="aiKey" type="password" autocomplete="new-password" placeholder="${ai.keySaved ? '登録済み（変えるときだけ入力）' : ''}"></div>` : ''}</div>
    <p class="muted" id="aiNote"></p>
    <div class="actions"><button type="button" id="aiCheck">接続を確認</button><button type="button" class="primary" id="aiSave">保存</button><span id="aiFound" class="muted" role="status"></span></div></section>
  <section><h2>負荷エージェントの追加</h2><div id="workers"><p class="muted">読み込み中です。</p></div></section>
  <section><h2>テストの上限</h2>
    <p class="muted">テスト実行で指定できる最大ユーザー数を決めます。上げても、負荷生成の Pod 1つでその人数を出せるとは限りません。レポートの「負荷をかける側の最大CPU」が80%を超えないことを確かめてください。</p>
    <div class="grid"><div><label for="maxUsers">最大ユーザー数の上限（人）</label><input id="maxUsers" type="number" min="1" max="100000" value="${window.gangiFeatures.maxUsers}"></div></div>
    <div class="actions"><button type="button" class="primary" id="limitSave">保存</button><span id="limitSaved" class="muted" role="status"></span></div></section>
  <section><h2>機会損失の試算の前提</h2>
    <label class="check"><input type="checkbox" id="lossOn" ${window.gangiFeatures.lossEstimate ? 'checked' : ''}>レポートに機会損失の試算を表示する</label>
    <label for="lossTarget">対象のシステム</label><select id="lossTarget" style="max-width:480px"><option value="public">一般向け（離脱で試算）</option><option value="internal" ${window.gangiFeatures.lossTarget === 'internal' ? 'selected' : ''}>社内（待ち時間の人件費で試算）</option></select>
    <div id="lossPublic" ${window.gangiFeatures.lossTarget === 'internal' ? 'hidden' : ''}>
    <p class="muted">応答の遅さによる機会損失を、レポートで試算します。損失額には、訪問数、購入率、注文単価の3つが必要です。空欄なら離脱率だけを出します。保存済みのレポートにも適用します。</p>
    <div class="grid"><div><label for="bounce">速いときの離脱率（%）</label><input id="bounce" type="number" min="1" max="99" value="${window.gangiFeatures.bouncePercent}"></div>
      <div><label for="visitors">1時間の訪問数（人）</label><input id="visitors" type="number" min="1" value="${window.gangiFeatures.visitorsPerHour ?? ''}"></div>
      <div><label for="buyPct">速いときの購入率（%）</label><input id="buyPct" type="number" min="0.01" max="100" step="0.01" value="${window.gangiFeatures.buyPercent ?? ''}"></div>
      <div><label for="amount">注文単価（円）</label><input id="amount" type="number" min="1" value="${window.gangiFeatures.orderAmount ?? ''}"></div></div>
    ${reportList.length ? `<label for="visitorsFrom">訪問数を過去の負荷レポートから入れる</label><select id="visitorsFrom" style="max-width:480px"><option value="">使わない（手で入力する）</option>${reportList.map(x => `<option value="${esc(x.id)}">${esc(new Date(x.startedAt).toLocaleString('ja-JP'))}　${esc(x.title || x.scenarioName)}</option>`).join('')}</select>
    <p class="muted" id="visitorsNote" role="status">シナリオ1回を1回の訪問とみなし、テスト全体の平均を1時間あたりにします。負荷テストの値で、実際の訪問数ではありません。</p>` : ''}
    <h3>「中」の増加率（%）</h3>
    <p class="muted">読み込みが1秒のときに比べて、離脱が何%増えるかです。点の間は直線で補います。初期値は公開調査の値で、7秒以外は二次情報です。空欄にすると初期値に戻ります。10秒を超える時間は、10秒の値で止めます。</p>
    <div class="grid oneRow">${[3, 5, 6, 7, 10].map((s, i) => `<div><label for="inc${i}">${s}秒</label><input id="inc${i}" type="number" min="0" max="1000" step="0.1" value="${window.gangiFeatures.midIncreases[i]}"></div>`).join('')}</div>
    <h3>「厳しめ」の仮定</h3>
    <p class="muted">3秒までは Akamai の調査の値です。その先は、ここで指定する時間に全員が離れるとして、直線で結びます。調査の根拠はない仮定です。空欄にすると20秒に戻ります。</p>
    <div class="grid"><div><label for="allLeave">全員が離れる時間（秒）</label><input id="allLeave" type="number" min="4" max="600" value="${window.gangiFeatures.allLeaveSeconds}"></div></div>
    </div>
    <div id="lossInternal" ${window.gangiFeatures.lossTarget === 'internal' ? '' : 'hidden'}>
    <p class="muted">基準の時間を超えた待ち時間の人件費を、レポートで試算します。待ち時間はすべて仕事が止まるとみなすので、上限に近い値です。保存済みのレポートにも適用します。</p>
    <div class="grid"><div><label for="ops">1時間の操作回数</label><input id="ops" type="number" min="1" value="${window.gangiFeatures.operationsPerHour ?? ''}"></div>
      <div><label for="cost">1時間あたりの人件費（円）</label><input id="cost" type="number" min="1" value="${window.gangiFeatures.hourlyCost ?? ''}"></div>
      <div><label for="baseSec">基準の時間（秒）</label><input id="baseSec" type="number" min="0" max="600" step="0.1" value="${window.gangiFeatures.baseSeconds}"></div></div>
    ${reportList.length ? `<label for="opsFrom">操作回数を過去の負荷レポートから入れる</label><select id="opsFrom" style="max-width:480px"><option value="">使わない（手で入力する）</option>${reportList.map(x => `<option value="${esc(x.id)}">${esc(new Date(x.startedAt).toLocaleString('ja-JP'))}　${esc(x.title || x.scenarioName)}</option>`).join('')}</select>
    <p class="muted" id="opsNote" role="status">リクエスト1件を1回の操作とみなし、テスト全体の平均を1時間あたりにします。負荷テストの値で、実際の操作回数ではありません。</p>` : ''}
    </div>
    <div class="actions"><button type="button" class="primary" id="lossSave">保存</button><span id="lossSaved" class="muted" role="status"></span></div>
    <details id="lossRef" style="margin-top:20px" ${window.gangiFeatures.lossTarget === 'internal' ? 'hidden' : ''}><summary>値を決めるときの参考</summary>
      <h3>自社の値の調べ方（あれば最優先）</h3>
      ${table(['項目', '調べ方'], [
        ['速いときの離脱率', 'アクセス解析で、読み込みが速い（目安は2秒未満）訪問の直帰率を見ます。分からなければ 30% のままにします（仮の値です）。'],
        ['1時間の訪問数', 'アクセス解析の訪問数（セッション数）です。影響を知りたい時間帯の値を使います。'],
        ['速いときの購入率', '同じ速い訪問のうち、注文まで進んだ割合です。'],
        ['注文単価（円）', '売上データの、1件あたりの平均金額です。']])}
      <h3>応答の遅さと離脱の公開調査</h3>
      ${table(['調査', '内容', '対象'], [
        ['https://www.thinkwithgoogle.com/_qs/documents/57/mobile-page-speed-new-industry-benchmarks.pdf', 'Google (2017)', '読み込みが1秒から7秒になると、直帰する確率が113%増える。3秒を超えると53%が離れる', 'モバイル'],
        ['https://www.metricuno.com/page-speed-conversion-statistics', 'Google / SOASTA (2017、他社の記事)', '読み込みが1秒から3秒で32%、5秒で90%、6秒で106%、10秒で123%、直帰する確率が増える（二次情報で、Google の原典は未確認）', 'モバイル'],
        ['https://www.retailtouchpoints.com/news/milliseconds-matter-a-0-1-second-delay-can-hurt-conversions-7/18145/', 'Akamai (2017、紹介記事)', '2秒の遅れで直帰率が103%増える。100msの遅れで購入率が最大7%下がる', '大手の通販サイト'],
        ['https://web.dev/case-studies/milliseconds-make-millions', 'Google / Deloitte', '0.1秒速くなると、通販の購入率が8.4%上がる', 'モバイルの37ブランド']]
        .map(([url, name, text, target]) => [`<a href="${url}" target="_blank" rel="noopener noreferrer">${name}</a>`, text, target]))}
      <p class="muted">調査の対象や時期が違うため、自社にそのまま当てはまるとは限りません。</p></details></section>
  <section><h2>レポートの色分け</h2>
    <p class="muted">目標を超えた値の色と、表示に時間がかかった画面の目印を決めます。合否は変わりません。保存済みのレポートにも適用します。</p>
    <div class="grid"><div><label for="missPct">赤にする超過の割合（%以上。未満はオレンジ）</label><input id="missPct" type="number" min="1" max="1000" value="${window.gangiFeatures.missPercent}"></div>
      <div><label for="gapMs">「受信から表示まで」を赤文字にする時間（ms以上）</label><input id="gapMs" type="number" min="1" max="60000" value="${window.gangiFeatures.renderGapMillis}"></div></div>
    <div class="actions"><button type="button" class="primary" id="colorSave">保存</button><span id="colorSaved" class="muted" role="status"></span></div></section>
  <section><h2>データメッシュの機能</h2>
    <label class="check"><input type="checkbox" id="meshOn" ${document.body.classList.contains('no-mesh') ? '' : 'checked'}>データメッシュの機能を使う</label>
    <p class="muted">外すと、データプロダクトの評価、データ到達の確認、コンシューマーラグ、他ドメインへの影響、カタログへの反映を表示せず、テストでも確認しません。登録した内容は残ります。</p>
    <span id="meshSaved" class="muted" role="status"></span></section>
  <section><h2>一括設定</h2>
    <p class="muted">ドメイン、クラスタ、監視Pod、Trino、ディスク監視、データプロダクトを、1つの JSON から登録します。同じ名前は上書きします。JSON は <code>script/collect-setup.py</code> でクラスタから作れます。</p>
    <div class="grid"><div><label for="sfile">JSON ファイルを選ぶ</label><input id="sfile" type="file" accept=".json,application/json"></div>
      <div><label for="spaste">または、ここに貼り付ける（画面には表示しません）</label><input id="spaste" type="password" autocomplete="off"></div></div>
    <div class="actions"><button type="button" id="splan">内容を確認</button><span id="sfound" class="muted" role="status"></span></div>
    <div id="sitems"></div></section>
  <section><h2>初期化</h2>
    <p class="muted">次の登録と結果をすべて消します。元に戻せません。残したいシナリオは、先に「シナリオ作成」で書き出してください。</p>
    ${table(['消すもの', '件数'], [['ドメイン', hosts.filter(h => !h.fixed).length], ['シナリオ', scenarioList.length], ['監視Pod', targets.length],
      ['ディスク監視', disks.length], ['データプロダクト', products.length], ['レポート', reportList.length], ['定期実行', scheduleList.length]])}
    <p class="muted">監視するクラスタ、Trino、AI評価の接続先は残ります。起動時に指定したドメインも残ります。Trino が使うドメインは、初期化の後にもう一度登録してください。</p>
    <label class="check"><input type="checkbox" id="resetOk">元に戻せないことを確認しました</label>
    <div class="actions"><button type="button" id="reset" disabled>初期化する</button><span id="resetDone" class="muted" role="status"></span></div></section>`;
  const showWorkers = (w, note) => {
    if (!$('workers')) return;
    if (!w.enabled) {
      $('workers').innerHTML = '<p class="muted">負荷エージェントは使っていません。負荷は、このアプリの Pod が出します。増やす手順はドキュメントの「負荷エージェントを使う」を見てください。</p>';
      return;
    }
    if (w.replicas == null) {
      $('workers').innerHTML = `<p class="muted">負荷エージェントを使う設定です。台数を読めません: ${esc(w.message)}</p>`;
      return;
    }
    $('workers').innerHTML = `<p class="muted">負荷を出す Pod の台数を変えます。準備のできた Pod を、テストの開始時にすべて使います。テストの実行中は変えられません。</p>
      <div class="grid"><div><label for="workerCount">台数（1〜${w.max}）</label><input id="workerCount" type="number" min="1" max="${w.max}" value="${w.replicas}"></div></div>
      <p class="muted">指定 ${w.replicas}台、準備のできた Pod ${w.ready}台</p>
      <div class="actions"><button type="button" class="primary" id="workerSave">保存</button><button type="button" id="workerReload">状態を更新</button><span class="muted" role="status">${esc(note || '')}</span></div>`;
    $('workerSave').onclick = guard(async () => {
      showWorkers(await api('/workers', {method: 'PUT', body: {replicas: Number($('workerCount').value)}}), '保存しました。');
    });
    $('workerReload').onclick = guard(async () => showWorkers(await api('/workers')));
  };
  // クラスタの応答が遅くても、設定画面の残りは先に使えるようにする
  api('/workers').then(w => showWorkers(w), () => showWorkers({enabled: true, replicas: null, message: '読み込めませんでした'}));
  // 1件の設定にまとめて保存するので、変えない項目は今の値を送る
  const saveFeatures = async change => {
    await api('/features', {method: 'PUT', body: {...window.gangiFeatures, ...change}});
    await applyFeatures();
  };
  $('colorSave').onclick = guard(async () => {
    await saveFeatures({missPercent: Number($('missPct').value), renderGapMillis: Number($('gapMs').value)});
    $('colorSaved').textContent = '保存しました。';
  });
  $('lossOn').onchange = guard(async () => {
    await saveFeatures({lossEstimate: $('lossOn').checked});
    $('lossSaved').textContent = '保存しました。';
  });
  if ($('visitorsFrom')) $('visitorsFrom').onchange = guard(async () => {
    const id = $('visitorsFrom').value;
    if (!id) return;
    const r = await api(`/reports/${id}`);
    const runs = r.scenarios.reduce((sum, x) => sum + x.runs, 0);
    const visitors = r.durationSeconds > 0 ? Math.round(runs * 3600 / r.durationSeconds) : 0;
    if (!visitors) {
      $('visitorsNote').textContent = 'このレポートには、シナリオの実行回数の記録がありません。';
      return;
    }
    $('visitors').value = visitors;
    $('visitorsNote').textContent = '訪問数を入れました。「保存」を押すと反映します。';
  });
  $('lossTarget').onchange = () => {
    const internal = $('lossTarget').value === 'internal';
    $('lossInternal').hidden = !internal;
    $('lossPublic').hidden = $('lossRef').hidden = internal;
  };
  if ($('opsFrom')) $('opsFrom').onchange = guard(async () => {
    const id = $('opsFrom').value;
    if (!id) return;
    const r = await api(`/reports/${id}`);
    const requests = r.stages.reduce((sum, x) => sum + x.requests, 0);
    const ops = r.durationSeconds > 0 ? Math.round(requests * 3600 / r.durationSeconds) : 0;
    if (!ops) {
      $('opsNote').textContent = 'このレポートには、リクエストの記録がありません。';
      return;
    }
    $('ops').value = ops;
    $('opsNote').textContent = '操作回数を入れました。「保存」を押すと反映します。';
  });
  $('lossSave').onclick = guard(async () => {
    const value = id => $(id).value.trim() === '' ? null : Number($(id).value);
    await saveFeatures({bouncePercent: value('bounce'), visitorsPerHour: value('visitors'), buyPercent: value('buyPct'), orderAmount: value('amount'), midIncreases: [0, 1, 2, 3, 4].map(i => value('inc' + i)), allLeaveSeconds: value('allLeave'),
      lossTarget: $('lossTarget').value, operationsPerHour: value('ops'), hourlyCost: value('cost'), baseSeconds: value('baseSec')});
    $('baseSec').value = window.gangiFeatures.baseSeconds;
    $('allLeave').value = window.gangiFeatures.allLeaveSeconds;
    // 空欄は初期値になるので、保存された値を入れ直す
    window.gangiFeatures.midIncreases.forEach((v, i) => { $('inc' + i).value = v; });
    $('lossSaved').textContent = '保存しました。';
  });
  $('limitSave').onclick = guard(async () => {
    await saveFeatures({maxUsers: Number($('maxUsers').value)});
    $('limitSaved').textContent = '保存しました。';
  });
  $('meshOn').onchange = guard(async () => {
    await saveFeatures({dataMesh: $('meshOn').checked});
    $('meshSaved').textContent = '保存しました。';
  });
  $('splan').onclick = guard(async () => {
    const chosen = $('sfile').files[0];
    const text = $('spaste').value.trim() || (chosen ? await chosen.text() : '');
    if (!text) throw new Error('JSON のファイルを選ぶか、貼り付けてください');
    let file;
    try { file = JSON.parse(text); } catch { throw new Error('JSON として読めません'); }
    const plan = await api('/setup', {method: 'POST', body: {apply: false, file}});
    $('spaste').value = '';
    $('sfile').value = '';
    $('sfound').textContent = plan.skippedProducts ? `Trino の表でないデータプロダクト ${plan.skippedProducts}件は対象外です。` : '';
    $('sitems').innerHTML = table(['種類', '名前', '登録'], plan.items.map(i => [i.kind, esc(i.name), i.update ? '上書き' : '新規']))
      + `<label class="check"><input type="checkbox" id="sok">対象は自分が管理している、または許可を得た環境です</label>
      <div class="actions"><button type="button" class="primary" id="sapply">登録する</button></div>`;
    $('sapply').onclick = guard(async () => {
      await api('/setup', {method: 'POST', body: {apply: true, consent: $('sok').checked, file}});
      await settings();
      $('sfound').textContent = `${plan.items.length}件を登録しました。`;
    });
  });
  $('resetOk').onchange = () => { $('reset').disabled = !$('resetOk').checked; };
  $('reset').onclick = guard(async () => {
    if (!confirm('ドメイン、シナリオ、監視Pod、ディスク監視、データプロダクト、レポート、定期実行をすべて消します。元に戻せません。よろしいですか？')) return;
    await api('/reset', {method: 'POST', body: {confirm: true}});
    bellForget();
    await settings();
    $('resetDone').textContent = '初期化しました。';
  });
  const aiForm = () => ({url: $('aiUrl').value.trim(), model: $('aiModel').value.trim(), authorization: $('aiAuth').value.trim(), provider: $('aiProvider').value, apiKey: $('aiKey') ? $('aiKey').value.trim() : ''});
  const aiNote = () => {
    $('aiNote').textContent = $('aiProvider').value === 'claude'
      ? (ai.canSaveKey
        ? 'キーは「API キー」に入力します。認証ヘッダーは空欄にします。レポートの内容は Anthropic に送られ、利用料がかかります。'
        : 'API キーは環境変数 GANGI_SECRET_名前 に設定し、${secret.名前} で指定します。レポートの内容は Anthropic に送られ、利用料がかかります。') : '';
  };
  aiNote();
  // 種類を変えたら、その種類の例を入れる
  $('aiProvider').onchange = () => {
    const claude = $('aiProvider').value === 'claude';
    $('aiUrl').value = claude ? 'https://api.anthropic.com' : '';
    $('aiModel').value = claude ? 'claude-opus-5-6' : 'qwen4-35b-a3b';
    $('aiAuth').value = claude && !ai.canSaveKey ? '${secret.anthropic}' : '';
    aiNote();
  };
  $('aiCheck').onclick = guard(async () => {
    $('aiFound').textContent = '確認中…';
    try {
      const models = await api('/ai/check', {method: 'POST', body: aiForm()});
      $('aiFound').textContent = `接続できました。モデル: ${models.join('、') || 'なし'}`;
    } catch (e) { $('aiFound').textContent = ''; throw e; }
  });
  $('aiSave').onclick = guard(async () => {
    const saved = await api('/ai', {method: 'PUT', body: aiForm()});
    // 入力したキーは画面に残さない
    if ($('aiKey')) { $('aiKey').value = ''; $('aiKey').placeholder = saved.keySaved ? '登録済み（変えるときだけ入力）' : ''; }
    $('aiFound').textContent = '保存しました。';
  });
  $('save').onclick = guard(async () => {
    const name = $('cn').value.trim();
    if (!name) throw new Error('クラスタ名を入れてください');
    await api('/clusters/' + encodeURIComponent(name), {method: 'PUT', body: {url: $('cu').value, token: $('ct').value, ca: $('cc').value}});
    await settings();
    $('checked').textContent = name + ' を保存しました。「接続確認」で確かめてください。';
  });
  view.querySelectorAll('[data-check]').forEach(a => a.onclick = guard(async e => {
    e.preventDefault();
    $('checked').textContent = '確認中…';
    try {
      const r = await api(`/clusters/${encodeURIComponent(a.dataset.check)}/check`, {method: 'POST', body: {namespace: $('cp').value.trim()}});
      $('checked').textContent = `✓ ${a.dataset.check} に接続できました（Pod ${r.pods}個）`;
    } catch (err) { $('checked').textContent = ''; throw err; }
  }));
  view.querySelectorAll('[data-del]').forEach(a => a.onclick = guard(async e => {
    e.preventDefault();
    if (!confirm(a.dataset.del + ' の接続情報を削除しますか？')) return;
    await api('/clusters/' + encodeURIComponent(a.dataset.del), {method: 'DELETE'});
    await settings();
  }));
}

/* ---- テスト設定 ---- */
/* values には目標人数を渡す */
const TEST_KINDS = {
  load: {label: '性能テスト', mode: 'normal', thinking: true, values: t => ({start: 10, max: t, lo: 10, hi: 10, sec: 60}),
    note: '目標人数まで段階的に増やし、件/秒と応答時間を確かめます。表示系と更新系の基準は、シナリオの編集でステップごとに指定します。'},
  stress: {label: '限界テスト', mode: 'limit', thinking: false, values: t => ({start: 10, max: Math.max(200, t * 4), lo: 20, hi: 40, sec: 30}),
    note: '目標を超えるまで人数を増やして、限界を絞り込みます。壊れ方を続けて見る場合は「通常テスト」にして、自動停止を外します。'},
  endurance: {label: '耐久テスト', mode: 'normal', thinking: true, values: t => ({start: t, max: t, lo: 1, hi: 1, sec: 3600}),
    note: '目標人数のまま流し続けます（同じ人数で流す時間は最大86400秒＝24時間）。メモリの増え続けは、監視するPodを登録した場合に知らせます。途中で Gangi Performance Suite を再起動すると中断します。'},
  spike: {label: 'スパイクテスト', mode: 'spike', thinking: true, values: t => ({start: Math.max(1, Math.round(t / 5)), max: Math.max(2, t), sec: 60, spikeSec: 60}),
    note: '目標人数の2割で流してから、一気に目標人数へ増やし、また戻します。急な混雑に耐えられるか、戻した後に回復するかを確かめます。'}
};

/* 今から始めた場合の、時刻ごとの人数。限界探索の後半は人数が決まらないので帯で示す */
function planChart(levels, step, extra) {
  const start = new Date(), ramp = levels.length * step, total = ramp + extra;
  const at = s => new Date(start.getTime() + s * 1000);
  const hm = s => {
    const d = at(s), time = d.toLocaleTimeString('ja-JP', {hour: '2-digit', minute: '2-digit', ...(total < 600 ? {second: '2-digit'} : {})});
    return d.toDateString() === start.toDateString() ? time : `${d.getMonth() + 1}/${d.getDate()} ${time}`;
  };
  const top = Math.max(...levels) * 1.15;
  const x = s => 52 + 456 * s / total, y = u => 190 - 170 * u / top;
  const points = levels.map((u, i) => `${x(i * step)},${y(u)} ${x((i + 1) * step)},${y(u)}`).join(' ');
  const ticks = [0, .25, .5, .75, 1];
  return `<svg viewBox="0 0 540 240" role="img" aria-label="開始から終了予定までの仮想ユーザー数">
    ${[0, .5, 1].map(f => `<line x1="52" x2="508" y1="${y(top * f)}" y2="${y(top * f)}" stroke="#e1e6ea"/>
      <text x="44" y="${y(top * f) + 4}" text-anchor="end" font-size="12" fill="#52606d">${Math.round(top * f)}人</text>`).join('')}
    ${extra ? `<rect x="${x(ramp)}" y="20" width="${x(total) - x(ramp)}" height="170" fill="#c2510c" fill-opacity=".1"/>
      <text x="${(x(ramp) + x(total)) / 2}" y="36" text-anchor="middle" font-size="12" fill="#8a4b00">限界調査（目安）</text>` : ''}
    <polygon fill="#1b57b8" fill-opacity=".12" points="${x(0)},190 ${points} ${x(ramp)},190"/>
    <polyline fill="none" stroke="#1b57b8" stroke-width="2.5" points="${points}"/>
    ${levels.map((u, i) => `<rect x="${x(i * step)}" y="20" width="${x(step) - x(0)}" height="170" fill="transparent"><title>${hm(i * step)}〜${hm((i + 1) * step)}　${u}人</title></rect>`).join('')}
    ${ticks.map(f => `<line x1="${x(total * f)}" x2="${x(total * f)}" y1="190" y2="195" stroke="#8593a0"/>
      <text x="${x(total * f)}" y="210" text-anchor="${f === 0 ? 'start' : f === 1 ? 'end' : 'middle'}" font-size="12" fill="#52606d">${hm(total * f)}</text>`).join('')}
    <text x="52" y="232" font-size="12" fill="#16212c" font-weight="600">開始 ${hm(0)}</text>
    <text x="508" y="232" text-anchor="end" font-size="12" fill="#16212c" font-weight="600">${extra ? '終了（最長の目安）' : '終了予定'} ${hm(total)}</text></svg>`;
}

async function test(id) {
  // 「もう一度テスト」は、そのレポートの条件を入れて開く
  const again = id?.startsWith('again-') ? (await api('/reports/' + encodeURIComponent(id.slice(6)))).config : null;
  const [list, targets] = await Promise.all([api('/scenarios'), api('/targets')]);
  const [disks, hosts, products] = await Promise.all([api('/disks'), api('/hosts'), api('/products')]);
  if (!list.length) { view.innerHTML = '<section>先に<a href="#scenarios">シナリオ</a>を登録してください。</section>'; return; }
  const num = (label, key, value, step = 1) => `<div><label for="${key}">${label}</label><input id="${key}" type="number" min="0" step="${step}" value="${value}"></div>`;
  // ドメインはカテゴリとして見出しにする（登録したドメインの表示名を添える）
  const domainOf = s => hosts.find(h => covers(h.host, hostOf(s.baseUrl)))?.host || hostOf(s.baseUrl);
  const domainName = host => { const h = hosts.find(x => x.host === host); return esc(host) + (h?.note ? `（${esc(h.note)}）` : ''); };
  const groups = [...new Set(list.map(domainOf))].sort().map(host => [host, list.filter(s => domainOf(s) === host)]);
  view.innerHTML = `<div><h1>テスト実行</h1><div class="muted">段階的に人数を増やして、どこまで耐えられるかを調べます</div></div>
  <p id="againNote" class="muted" role="status" hidden></p>
  <section><h2>シナリオ</h2><p class="muted">複数選ぶと、仮想ユーザーが繰り返すたびに、割合に応じてランダムに選んで実行します。</p>
    <div class="actions" style="margin:0 0 12px"><button type="button" id="choose">ドメインとシナリオを選ぶ</button></div>
    <p id="composite" class="composite" hidden></p>
    <div class="scroll"><table class="mix"><thead><tr><th scope="col">シナリオ</th><th scope="col">対象</th><th scope="col">ステップ</th><th scope="col">実行割合</th><th scope="col">操作</th></tr></thead>
    ${groups.map(([host, found]) => `<tbody data-host="${esc(host)}"><tr class="cat"><th scope="rowgroup" colspan="5">${domainName(host)}</th></tr>${found.map(s => `<tr>
      <td><input type="checkbox" class="sc" value="${s.id}" ${s.id === id ? 'checked' : ''} hidden>${esc(s.name)}</td><td class="muted">${esc(s.baseUrl)}</td><td>${s.steps.length}</td>
      <td><span class="share"><input type="number" class="weight" min="1" max="100" data-for="${s.id}" aria-label="${esc(s.name)}の実行割合">%</span></td>
      <td><button type="button" class="unpick" data-id="${s.id}" aria-label="${esc(s.name)} を外す">外す</button></td></tr>`).join('')}</tbody>`).join('')}</table></div>
    <p id="mixNote" class="muted"></p></section>
  <dialog id="pickDialog" class="wide" aria-label="ドメインとシナリオを選ぶ"></dialog>
  <section><h2>テストの種類</h2><div class="actions" style="margin:0">${Object.entries(TEST_KINDS).map(([k, v]) =>
    `<button type="button" data-kind="${k}">${v.label}</button>`).join('')}</div>
    <p class="muted" id="kindNote">選ぶと、下の設定が入ります。あとから変更できます。</p><div class="grid">
    <label class="check"><input type="radio" name="mode" value="normal" checked>通常テスト（最大人数まで上げて終了します）</label>
    <label class="check"><input type="radio" name="mode" value="limit">限界を探す（目標を超えるまで上げ、間を絞り込みます）</label>
    <label class="check" style="display:none"><input type="radio" name="mode" value="spike">スパイク（一気に増やして戻し、耐えられるか・回復するかを確かめます）</label></div></section>
  <div class="cols">
    <section><h2>負荷のかけ方</h2><div class="grid">${num('開始ユーザー数', 'start', 10)}${num('最大ユーザー数', 'max', 100)}
      ${num('1回に増やす人数（最小）', 'lo', 10)}${num('1回に増やす人数（最大）', 'hi', 30)}${num('同じ人数で流す時間（秒）', 'sec', 30)}<div id="spikeBox" hidden>${num('急増を保つ時間（秒）', 'spikeSec', 60)}</div></div>
      <p class="muted" id="spikeNote" hidden>開始ユーザー数（ふだん）で流し、最大ユーザー数（急増）へ一度に増やしてから、ふだんに戻します。「同じ人数で流す時間」は、急増の前と後の長さです。3つの区間がすべて目標内なら合格です。</p>
      <h2 style="margin-top:18px">シンキング時間</h2>
      <div class="setting tip inline"><label class="check"><input type="checkbox" id="think" aria-describedby="think-hint">シンキング時間を入れる</label><span class="tipMark" tabindex="0" aria-label="詳しい説明" aria-describedby="think-hint">?</span>
        <span id="think-hint" role="tooltip">性能テストと耐久テストは入れる、限界テストは入れないが標準です。外すと、応答を受けたらすぐ次を送ります。同じ人数でも負荷が大きく増えます。秒数はシナリオの編集で指定します。</span></div>
      <p class="muted">性能テストと耐久テストは入れる、限界テストは入れないが標準です。</p>
      <h2 style="margin-top:18px">画面の表示時間</h2>
      <div class="setting tip inline"><label class="check"><input type="checkbox" id="render" aria-describedby="render-hint">画面の表示時間も測る</label><span class="tipMark" tabindex="0" aria-label="詳しい説明" aria-describedby="render-hint">?</span>
        <span id="render-hint" role="tooltip">負荷の間、記録用ブラウザで1人分を繰り返し動かし、表示の完了、JavaScript の実行の時間を測ります（recorder コンテナが必要）。1つの人数で20回以上測れると、画面を開くステップの合否と「快適に使える上限」を表示時間で判定します（20回未満は参考値）。注文などの操作は、その回数だけ追加で実行されます。限界を探すテストでは測りません。</span></div>
      <p class="muted">画面の表示時間でも合否を判定します（recorder コンテナが必要）。</p>
      <h2 style="margin-top:18px">完了時間</h2><div class="grid"><div><label for="mins">所要時間（分、空欄は指定しない）</label><input id="mins" type="number" min="1" max="1440"></div>
      <div><label for="until">または終了時刻</label><input id="until" type="time"></div></div>
      <p class="muted" id="finishNote">指定すると、間に合うように「同じ人数で流す時間」を自動で決め、時間になったら終了します。</p>
      <div id="narrow" hidden><h2 style="margin-top:18px">限界の絞り込み</h2>
      <p class="muted">まず上の設定で人数を増やし、目標を超えたら、超えなかった人数との間を半分ずつ試して限界を探します。下の4つで、その探し方を決めます。</p>
      ${[['prec', '限界を何人単位まで調べるか', 5, '人', '小さいほど細かく分かりますが、時間がかかります。5なら、限界を5人以内の誤差で求めます。'],
         ['rep', '限界を何回測るか', 3, '回', '1〜5回。結果は、各回の限界の真ん中の値（中央値）です。'],
         ['cool', '測り直す前に負荷を下げる時間', 10, '秒', '対象が落ち着くのを待ちます。0なら待ちません。'],
         ['soak', '最後に限界の人数をかけ続ける時間', 0, '秒', '限界の人数で長く流しても目標内かを確かめます。0なら行いません。']]
        .map(([key, label, value, unit, hint]) => `<div class="setting tip"><label for="${key}">${label} <span class="tipMark" aria-hidden="true">?</span></label>
          <span class="unit"><input id="${key}" type="number" step="1" min="0" value="${value}" aria-describedby="${key}-hint">${unit}</span>
          <span class="muted" id="${key}-hint">${hint}</span></div>`).join('')}
      </div></section>
    <section><h2>増え方のプレビュー</h2><div id="preview"></div><div id="planBox" class="planText"><h3>増え方の内容</h3><p id="planNote" class="summary" role="status"></p></div><div id="narrowBox" class="planText"><h3>限界調査内容</h3><p id="narrowNote" class="summary" role="status"></p></div>
      <div class="actions"><button type="button" id="reroll">乱数を引き直す</button></div></section>
    <section class="mesh"><h2>他ドメインへの影響（任意）</h2>
      <p class="muted">負荷をかけないシナリオを1人だけ流し続け、負荷の前と負荷中の応答時間を比べます。応答が1.5倍かつ0.1秒以上遅くなる、エラーが増える、SLO を満たさない場合は不合格です。</p>
      <div id="watchList">${list.map(s => `<label class="check"><input type="checkbox" class="watch" value="${s.id}">${esc(s.name)}（${esc(hostOf(s.baseUrl))}）</label>`).join('')}</div>
      <div class="grid">${num('負荷の前に基準を測る時間（秒）', 'baseSec', 30)}</div></section>
    <section class="mesh"><h2>コンシューマーラグ（任意）</h2>
      <p class="muted">テストの間、3秒おきに読みます。取得元は Kafka Exporter の /metrics か、Prometheus の問い合わせ URL です（登録したドメインに限ります）。</p>
      <div id="lagList"></div>
      <div class="actions"><button type="button" id="lagAdd">監視先を追加</button><span class="muted">クラスタごとに追加できます（5つまで）。</span></div></section>
    <section><h2>合格基準</h2><div class="grid"><div><label for="pct">応答時間の基準</label><select id="pct"><option value="95">p95（95%がこの時間内）</option><option value="90">p90（90%がこの時間内）</option></select></div>${num('応答時間（秒以内）', 'goal', 1, 0.1)}${num('エラー率（%未満）', 'err', 1, 0.1)}${num('目標人数（人以上）', 'tgt', 50)}</div>
      <label class="check"><input type="checkbox" id="auto" checked>エラー率が10%を超えたら自動で停止する</label></section>
    <section class="mesh"><h2>データプロダクトの評価（任意）</h2>
      ${products.length ? products.map(p => `<label class="check"><input type="checkbox" class="product" value="${p.id}">${esc(p.name)}</label>`).join('')
        + `<label class="check"><input type="checkbox" id="allProducts">すべて選ぶ</label>
      <div class="grid">${num('負荷の後、反映を待つ時間（秒）', 'settle', 60)}<div><label for="orderVar">注文番号の「取り出す値」の名前</label><input id="orderVar" value="orderId"></div></div>`
        : '<p class="muted">登録がありません。「監視Pod」で定義ファイルから登録します。</p>'}</section>
    <section><h2>監視するPod</h2>${targets.map(t => `<label class="check"><input type="checkbox" class="target" value="${t.id}" checked>${esc(t.name)}（${roles[t.role]}、${esc(t.namespace)}）</label>`).join('')
      || '<p class="muted">登録がありません。監視なしで実行します。</p>'}
      ${disks.map(d => `<label class="check"><input type="checkbox" class="disk" value="${d.id}" checked>ディスク：${esc(d.name)}（${esc(d.namespace)}）</label>`).join('')}
      <div class="actions"><a class="button" href="#pods">監視対象を登録</a></div></section>
  </div>
  <section><label class="check"><input type="checkbox" id="consent">対象は自分が管理している、または許可を得た環境です</label>
    <div class="actions"><button class="primary" id="go">テストを開始</button></div></section>`;
  const n = k => Number($(k).value);
  const picked = () => [...view.querySelectorAll('.sc:checked')].map(c => c.value);
  const weight = scenario => view.querySelector(`.weight[data-for="${scenario}"]`);
  const mixNote = () => {
    const ids = picked(), total = ids.reduce((sum, s) => sum + Number(weight(s).value), 0);
    view.querySelector('.mix').closest('.scroll').hidden = !ids.length;
    $('mixNote').innerHTML = !ids.length ? '<span class="ng">シナリオを選んでください</span>'
      : ids.length === 1 ? '' : total === 100 ? '割合の合計：100%' : `<span class="ng">割合の合計が ${total}% です。100% にしてください</span>`;
  };
  // 選び直したら均等に割り振る。あとから数字を直せる
  const share = () => {
    const ids = picked(), even = Math.floor(100 / (ids.length || 1));
    view.querySelectorAll('.sc').forEach(c => {
      const w = weight(c.value), at = ids.indexOf(c.value);
      w.value = at < 0 ? '' : at === 0 ? 100 - even * (ids.length - 1) : even;
      // 1本だけなら 100% で固定
      w.disabled = at < 0 || ids.length < 2;
      c.closest('tr').hidden = at < 0;
    });
    // 選んだものが無いドメインは見出しも出さない。2つ以上のドメインなら複合シナリオ
    const used = [...view.querySelectorAll('.mix tbody')].filter(body => {
      body.hidden = !body.querySelector('.sc:checked');
      return !body.hidden;
    }).map(body => body.dataset.host);
    $('composite').hidden = used.length < 2;
    $('composite').innerHTML = `<strong>複合シナリオ</strong>　${used.length}ドメイン（${used.map(domainName).join('、')}）・${ids.length}シナリオを混ぜて実行します`;
    mixNote();
  };
  const setPicked = ids => {
    view.querySelectorAll('.sc').forEach(c => c.checked = ids.includes(c.value));
    share();
  };
  view.querySelectorAll('.unpick').forEach(b => b.onclick = () => setPicked(picked().filter(x => x !== b.dataset.id)));
  // ポップアップは2段階。ドメインを選んでから、そのドメインのシナリオを選び、「反映」でシナリオ欄に入れる
  $('choose').onclick = () => {
    const dialog = $('pickDialog'), draft = new Set(picked());
    const scenariosOf = host => list.filter(s => domainOf(s) === host);
    // すでに選んだシナリオがあるドメインは、選んだ状態で開く
    const domains = new Set(list.filter(s => draft.has(s.id)).map(domainOf));
    const chooseDomains = () => {
      // ドメインは表で選ぶ。絞り込みと「選択中だけ表示」は行を隠すだけで、選択は変えない
      const rows = hosts.map(h => ({ host: h.host, note: h.note || '', found: scenariosOf(h.host).length }));
      dialog.innerHTML = `<h2>ドメインを選ぶ</h2>
        <p class="muted">複数のドメインを選ぶと、複合シナリオを組めます。</p>
        ${rows.length ? `<div class="pickTools">
          <input type="search" id="pickFilter" placeholder="ドメイン名・メモで絞り込む" aria-label="ドメインを絞り込む">
          <label class="check"><input type="checkbox" id="pickOnly">選択中だけ表示</label></div>
        <div class="pickList"><table class="pickTable">
          <thead><tr><th scope="col"><input type="checkbox" id="pickAll" aria-label="表示中をすべて選ぶ"></th><th scope="col">ドメイン</th><th scope="col">メモ</th><th scope="col">シナリオ</th></tr></thead>
          <tbody>${rows.map(r => `<tr class="${r.found ? '' : 'off'}">
            <td><input type="checkbox" value="${esc(r.host)}" aria-label="${esc(r.host)}" ${domains.has(r.host) ? 'checked' : ''} ${r.found ? '' : 'disabled'}></td>
            <td>${esc(r.host)}</td><td>${esc(r.note)}</td><td>${r.found}件</td></tr>`).join('')}</tbody></table>
          <p class="muted" id="pickNone" hidden>該当するドメインはありません</p></div>`
      : '<p class="muted">ドメインは、まだありません。<a href="#domains">ドメインを登録する</a></p>'}
        <p class="muted" role="status"></p>
        <div class="actions"><button type="button" class="primary" id="pickNext">次へ</button><button type="button" id="pickCancel">キャンセル</button></div>`;
      const boxes = [...dialog.querySelectorAll('.pickTable tbody input')];
      const shown = () => boxes.filter(c => !c.disabled && !c.closest('tr').hidden);
      const count = () => {
        boxes.forEach(c => { c.checked = domains.has(c.value); c.closest('tr').classList.toggle('on', c.checked); });
        const all = $('pickAll');
        if (all) {
          const now = shown(), on = now.filter(c => c.checked).length;
          all.checked = now.length > 0 && on === now.length;
          all.indeterminate = on > 0 && on < now.length;
          all.disabled = !now.length;
        }
        const total = rows.filter(r => domains.has(r.host)).reduce((sum, r) => sum + r.found, 0);
        dialog.querySelector('[role=status]').textContent = `選択中：${domains.size}ドメイン・シナリオ ${total}件`;
        $('pickNext').disabled = !domains.size;
      };
      const filter = () => {
        const word = $('pickFilter').value.trim().toLowerCase(), only = $('pickOnly').checked;
        rows.forEach((r, i) => {
          boxes[i].closest('tr').hidden = !`${r.host} ${r.note}`.toLowerCase().includes(word) || (only && !domains.has(r.host));
        });
        $('pickNone').hidden = boxes.some(c => !c.closest('tr').hidden);
        count();
      };
      boxes.forEach(c => {
        c.onchange = () => {
          c.checked ? domains.add(c.value) : domains.delete(c.value);
          filter();
        };
        // 行のどこを押しても、チェックを切り替える
        c.closest('tr').onclick = e => { if (e.target !== c) c.click(); };
      });
      if (rows.length) {
        $('pickFilter').oninput = filter;
        $('pickOnly').onchange = filter;
        $('pickAll').onchange = () => {
          const on = $('pickAll').checked;
          shown().forEach(c => on ? domains.add(c.value) : domains.delete(c.value));
          filter();
        };
      }
      $('pickCancel').onclick = () => dialog.close();
      $('pickNext').onclick = chooseScenarios;
      count();
    };
    const chooseScenarios = () => {
      // 外したドメインのシナリオは、反映しない
      const chosen = () => list.filter(s => draft.has(s.id) && domains.has(domainOf(s)));
      dialog.innerHTML = `<h2>シナリオを選ぶ</h2>
        <div class="pickList">${hosts.filter(h => domains.has(h.host)).map(h => {
          const found = scenariosOf(h.host);
          return `<fieldset><legend>${domainName(h.host)}　<span class="muted">${found.length}件</span></legend>${found.map(s => `<label class="check">
            <input type="checkbox" value="${s.id}" ${draft.has(s.id) ? 'checked' : ''}>${esc(s.name)}
            <span class="muted">${esc(s.baseUrl)}　${s.steps.length}ステップ</span></label>`).join('')}</fieldset>`;
        }).join('')}</div>
        <p class="muted" role="status"></p>
        <div class="actions"><button type="button" id="pickBack">戻る</button><button type="button" class="primary" id="pickOk">反映</button><button type="button" id="pickCancel">キャンセル</button></div>`;
      const count = () => {
        const now = chosen(), used = new Set(now.map(domainOf));
        dialog.querySelector('[role=status]').textContent = `選択中：${now.length}件` + (used.size > 1 ? `（複合シナリオ：${used.size}ドメイン）` : '');
      };
      dialog.querySelectorAll('.pickList input').forEach(c => c.onchange = () => {
        c.checked ? draft.add(c.value) : draft.delete(c.value);
        count();
      });
      $('pickBack').onclick = chooseDomains;
      $('pickCancel').onclick = () => dialog.close();
      $('pickOk').onclick = () => { dialog.close(); setPicked(chosen().map(s => s.id)); };
      count();
    };
    chooseDomains();
    dialog.showModal();
  };
  view.querySelectorAll('.weight').forEach(w => w.oninput = mixNote);
  share();
  // 前回の条件を入れる。許可の確認だけは、毎回チェックしてもらう
  const restore = c => {
    let missing = 0;
    const checkOnly = (selector, ids) => {
      const boxes = [...view.querySelectorAll(selector)];
      boxes.forEach(b => b.checked = (ids || []).includes(b.value));
      missing += (ids || []).filter(x => !boxes.some(b => b.value === x)).length;
    };
    const mixed = c.mix?.length ? c.mix : [{scenarioId: c.scenarioId}];
    checkOnly('.sc', mixed.map(m => m.scenarioId));
    share();
    mixed.forEach(m => { if (m.weight && weight(m.scenarioId)) weight(m.scenarioId).value = m.weight; });
    mixNote();
    checkOnly('.target', c.targetIds);
    checkOnly('.disk', c.diskIds);
    checkOnly('.product', c.productIds);
    checkOnly('.watch', c.watchIds);
    view.querySelector(`[name=mode][value=${['limit', 'spike'].includes(c.mode) ? c.mode : 'normal'}]`).checked = true;
    $('narrow').hidden = mode() !== 'limit';
    const values = {start: c.startUsers, max: c.maxUsers, lo: c.minIncrement, hi: c.maxIncrement, sec: c.stepSeconds,
      prec: c.precision, rep: c.repeats, cool: c.cooldownSeconds, soak: c.soakSeconds, baseSec: c.baselineSeconds,
      pct: c.percentile, goal: c.goalP95Seconds, err: c.maxErrorPercent, tgt: c.targetUsers,
      settle: c.settleSeconds, orderVar: c.orderIdVar, mins: c.maxSeconds ? Math.round(c.maxSeconds / 6) / 10 : null,
      };
    Object.entries(values).forEach(([k, v]) => { if (v != null && $(k)) $(k).value = v; });
    fillLags(c.lags?.length ? c.lags : c.lag ? [c.lag] : []);
    $('think').checked = !!c.thinking;
    $('render').checked = !!c.render;
    syncRender();
    if (c.mode === 'spike') $('spikeSec').value = c.soakSeconds;
    syncSpike();
    $('auto').checked = !!c.autoStop;
    seed = c.seed;
    $('againNote').hidden = false;
    $('againNote').textContent = missing ? '前回の条件を入れました。削除されたシナリオや監視対象は外れています。' : '前回の条件を入れました。';
  };
  // ラグの監視先。クラスタごとに1行。最後の1行は、消すと中身が空になる
  const addLag = (l = {}) => {
    if ($('lagList').children.length >= 5) return;
    $('lagList').insertAdjacentHTML('beforeend', `<div class="lagItem"><div class="stepRow lagRow">
      <label>名前（クラスタなど）<input class="lagName" placeholder="A クラスタ" value="${esc(l.name || '')}"></label>
      <label>取得元の URL（空欄は測らない）<input class="lagUrl" placeholder="http://localhost:8088/metrics" value="${esc(l.url || '')}"></label>
      <label>グループ名の一部（空欄は全部）<input class="lagGroup" value="${esc(l.group || '')}"></label>
      <label>ラグの上限（件、空欄は判定しない）<input class="lagMax" type="number" min="0" value="${l.maxLag ?? ''}"></label></div>
      <label>認証ヘッダー（必要な場合。値は \${secret.名前} で指定）<input class="lagAuth" placeholder="Bearer \${secret.prometheus}" value="${esc(l.headers?.Authorization || '')}"></label>
      <div class="actions"><button type="button" class="lagRemove">この監視先を削除</button></div></div>`);
    const item = $('lagList').lastElementChild;
    item.querySelector('.lagRemove').onclick = () => { item.remove(); if (!$('lagList').children.length) addLag(); $('lagAdd').disabled = false; };
    $('lagAdd').disabled = $('lagList').children.length >= 5;
  };
  const fillLags = list => { $('lagList').innerHTML = ''; (list.length ? list : [{}]).forEach(addLag); };
  const readLags = () => [...$('lagList').children].map(item => {
    const v = c => item.querySelector(c).value.trim();
    return v('.lagUrl') ? {name: v('.lagName'), url: v('.lagUrl'), group: v('.lagGroup'),
      maxLag: v('.lagMax') === '' ? null : Number(v('.lagMax')), headers: v('.lagAuth') ? {Authorization: v('.lagAuth')} : {}} : null;
  }).filter(Boolean);
  $('lagAdd').onclick = () => addLag();
  fillLags([]);
  const mode = () => view.querySelector('[name=mode]:checked').value;
  // 限界の測定では、画面の表示時間は測らない
  const syncRender = () => {
    const limit = mode() === 'limit';
    if (limit) $('render').checked = false;
    $('render').disabled = limit;
  };
  // スパイクでは、増やす人数と完了時間の指定は使わない
  const syncSpike = () => {
    const spike = mode() === 'spike';
    $('spikeBox').hidden = $('spikeNote').hidden = !spike;
    ['lo', 'hi'].forEach(k => $(k).closest('div').hidden = spike);
    ['mins', 'until'].forEach(k => { $(k).disabled = spike; if (spike) $(k).value = ''; });
  };
  // 指定がなければ 0。終了時刻は、過ぎていれば翌日とみなす
  const limitSeconds = () => {
    if ($('until').value) {
      const [h, m] = $('until').value.split(':').map(Number), end = new Date();
      end.setHours(h, m, 0, 0);
      if (end <= new Date()) end.setDate(end.getDate() + 1);
      return Math.round((end - new Date()) / 1000);
    }
    return Math.round(n('mins') * 60);
  };
  const spikePreview = () => {
    const base = n('start'), peak = n('max'), calm = n('sec'), burst = n('spikeSec');
    $('sec').readOnly = false;
    $('narrowBox').hidden = true;
    const ready = base >= 1 && peak > base && calm >= 1 && burst >= 1;
    // 図は、2つの時間の公約数を1目盛りにする
    const gcd = (a, b) => b ? gcd(b, a % b) : a;
    const unit = ready ? gcd(calm, burst) : 1;
    const levels = ready ? [[base, calm], [peak, burst], [base, calm]].flatMap(([users, sec]) => Array(Math.round(sec / unit)).fill(users)) : [];
    $('preview').innerHTML = ready ? `<div>所要時間 ${clock(calm * 2 + burst)}</div>${planChart(levels, unit, 0)}
      <div class="muted">人数の変化：${base} → ${peak} → ${base}</div>` : '<div class="ng">急増の人数（最大ユーザー数）は、開始ユーザー数より多くしてください</div>';
    $('planNote').textContent = `${base}人で${calm}秒流し、${peak}人へ一度に増やして${burst}秒、そのあと${base}人に戻して${calm}秒流します。`
      + `応答時間 p${n('pct')} が${n('goal')}秒以下、エラー率が${n('err')}%未満を、3つの区間すべてで満たせば合格です。`;
  };
  // 負荷レベルの数から、完了時間に収まる長さを決める
  const fit = steps => {
    const total = limitSeconds();
    $('sec').readOnly = total > 0;
    if (!total) return '';
    const rounds = mode() === 'limit' ? n('rep') * 3 : 0;
    const spare = total - (mode() === 'limit' ? rounds * n('cool') + n('soak') : 0);
    const sec = Math.floor(spare / (steps + rounds));
    $('sec').value = Math.max(1, sec);
    return sec < 10 ? '<div class="ng">同じ人数で流す時間が10秒未満になり、結果が安定しません。完了時間を延ばすか、1回に増やす人数を大きくしてください</div>' : '';
  };
  const preview = async () => {
    try {
      if (mode() === 'spike') {
        spikePreview();
        return;
      }
      const levels = await api(`/plan?start=${n('start')}&max=${n('max')}&min=${n('lo')}&inc=${n('hi')}&seed=${seed}`);
      const warning = fit(levels.length);
      // いまの値で何が起きるかを、1文で示す
      $('narrowBox').hidden = mode() !== 'limit';
      $('narrowNote').textContent = `目標を超えたら、誤差が${n('prec')}人以内になるまで絞り込みます。これを${n('rep')}回測り、`
        + (n('cool') > 0 ? `測り直しの前に${n('cool')}秒、負荷を下げます。` : '続けて測り直します。')
        + (n('soak') > 0 ? `最後に、限界の人数を${n('soak')}秒かけ続けます。` : '持続の確認は行いません。');
      // 限界探索は途中で超過するので、時間は目安（絞り込みは1回あたり約3試行で見積もる）
      const extra = n('rep') * 3 * (n('sec') + n('cool')) + n('soak');
      const limit = mode() === 'limit';
      const time = limit ? `最長の目安 ${clock(levels.length * n('sec') + extra)}` : `所要時間 ${clock(levels.length * n('sec'))}`;
      const by = n('lo') === n('hi') ? `${n('lo')}人ずつ` : `${n('lo')}〜${n('hi')}人ずつ`;
      const rise = n('start') >= n('max') ? `${n('max')}人のまま流します。` : `${n('start')}人から始め、${n('sec')}秒ごとに${by}増やします。`;
      const goal = `応答時間 p${n('pct')} が${n('goal')}秒以下、エラー率が${n('err')}%未満`;
      $('planNote').textContent = rise
        + (limit ? `目標（${goal}）を超えるまで、最大${n('max')}人まで上げます。負荷レベルは最大${levels.length}段階、最長の目安は${clock(levels.length * n('sec') + extra)}です。`
          : `${n('start') >= n('max') ? '' : `${n('max')}人まで上げて終了します。`}負荷レベルは${levels.length}段階、所要時間は${clock(levels.length * n('sec'))}です。${goal}なら合格です。`)
        + ($('think').checked ? 'シンキング時間を入れます。' : 'シンキング時間は入れません。')
        + ($('auto').checked ? 'エラー率が10%を超えたら、途中で停止します。' : '');
      $('preview').innerHTML = `<div>負荷レベル ${levels.length}段階　${time}</div>
        ${warning}
        ${n('sec') > 0 ? planChart(levels, n('sec'), limit ? extra : 0) : ''}
        <div class="muted">人数の変化：${levels.length > 14 ? levels.slice(0, 12).join(' → ') + ' → … → ' + levels.at(-1) : levels.join(' → ')}</div>`;
    } catch (e) { $('preview').textContent = e.message; }
  };
  view.querySelectorAll('[data-kind]').forEach(b => b.onclick = () => {
    const kind = TEST_KINDS[b.dataset.kind];
    view.querySelector(`[name=mode][value=${kind.mode}]`).checked = true;
    Object.entries(kind.values(n('tgt') || 50)).forEach(([k, v]) => $(k).value = v);
    $('think').checked = kind.thinking;
    syncRender();
    syncSpike();
    // 急増の途中で止まると回復を確かめられないので、自動停止を外す
    $('auto').checked = kind.mode !== 'spike';
    $('kindNote').textContent = kind.note;
    view.querySelectorAll('[data-kind]').forEach(o => o.classList.toggle('primary', o === b));
    $('narrow').hidden = mode() !== 'limit';
    preview();
  });
  ['start', 'max', 'lo', 'hi', 'sec', 'spikeSec', 'prec', 'rep', 'cool', 'soak', 'goal', 'err'].forEach(k => $(k).oninput = preview);
  ['pct', 'think', 'auto'].forEach(k => $(k).addEventListener('change', preview));
  $('mins').oninput = () => { $('until').value = ''; preview(); };
  $('until').oninput = () => { $('mins').value = ''; preview(); };
  view.querySelectorAll('[name=mode]').forEach(r => r.onchange = () => {
    $('think').checked = mode() !== 'limit';
    syncRender();
    syncSpike();
    $('auto').checked = mode() !== 'spike';
    $('narrow').hidden = mode() !== 'limit';
    preview();
  });
  $('reroll').onclick = () => { seed = Math.floor(Math.random() * 1e9); preview(); };
  if ($('allProducts')) $('allProducts').onchange = () => view.querySelectorAll('.product').forEach(c => { c.checked = $('allProducts').checked; });
  $('go').onclick = guard(async () => {
    // 終了時刻の指定は、開始を押した時点からの長さにする
    await preview();
    const maxSeconds = limitSeconds();
    const ids = picked();
    if (!ids.length) throw new Error('シナリオを選んでください');
    const mix = ids.length > 1 ? ids.map(s => ({scenarioId: s, weight: Number(weight(s).value)})) : [];
    if (mix.length && mix.reduce((sum, m) => sum + m.weight, 0) !== 100) throw new Error('シナリオの割合の合計を 100% にしてください');
    const watchIds = [...view.querySelectorAll('.watch:checked')].map(c => c.value);
    if (watchIds.some(w => ids.includes(w))) throw new Error('影響を見るシナリオは、負荷をかけるシナリオと別のものを選んでください');
    await api('/run', {method: 'POST', body: {productIds: [...view.querySelectorAll('.product:checked')].map(c => c.value), settleSeconds: $('settle') ? n('settle') : null, orderIdVar: $('orderVar')?.value, diskIds: [...view.querySelectorAll('.disk:checked')].map(c => c.value), watchIds, baselineSeconds: n('baseSec'), lags: readLags(), scenarioId: ids[0], mix, startUsers: n('start'), maxUsers: n('max'),
      minIncrement: mode() === 'spike' ? Math.max(1, n('max') - n('start')) : n('lo'), maxIncrement: mode() === 'spike' ? Math.max(1, n('max') - n('start')) : n('hi'), stepSeconds: n('sec'), seed, maxSeconds, thinking: $('think').checked, render: $('render').checked, goalP95Seconds: n('goal'), percentile: n('pct'),
      maxErrorPercent: n('err'), targetUsers: mode() === 'spike' ? n('max') : n('tgt'), autoStop: $('auto').checked, consent: $('consent').checked,
      targetIds: [...view.querySelectorAll('.target:checked')].map(c => c.value),
      mode: mode(), precision: n('prec'), repeats: n('rep'), cooldownSeconds: n('cool'), soakSeconds: mode() === 'spike' ? n('spikeSec') : n('soak')}});
    location.hash = 'running';
  });
  if (again) restore(again);
  await preview();
  // 開始時刻は「今」なので、画面を開いている間は進める
  clearInterval(timer);
  timer = setInterval(() => { if ($('preview')) preview(); else clearInterval(timer); }, 30000);
}

/* ---- 実行中 ---- */
/* 実行中の到着状況。基準を超えた値は赤にする */
function arrivalLive(list) {
  if (!list.length) return '';
  const sec = ms => (ms / 1000).toFixed(2) + '秒';
  const rows = list.map(a => {
    const lost = a.checked ? 100 * a.lost / a.checked : 0;
    return [esc(a.product), num(a.checked), num(a.arrived),
      lost > a.maxLostPercent ? `<span class="ng">${num(a.lost)}（${lost.toFixed(1)}%）</span>` : num(a.lost),
      num(a.pending) + (a.skipped ? `<div class="muted">確認していない ${num(a.skipped)}件</div>` : ''),
      a.arrived ? `<span class="${a.valueMs > a.sloSeconds * 1000 ? 'ng' : ''}">p${a.percentile} ${sec(a.valueMs)}</span><div class="muted">基準 ${a.sloSeconds}秒</div>` : '—',
      a.error ? esc(a.error) : '—'];
  });
  const charts = list.map(a => {
    const p = sample(a.points);
    if (!p.length) return '';
    // 到着の無い秒は0秒ではないので、線は直前の値でつなぎ、値の表示は「—」にする。最初の到着より前は描かない
    let held = null;
    const filled = p.map(q => ({...q, line: held = q.valueMs ?? held}));
    const timed = filled.slice(Math.max(0, filled.findIndex(q => q.line != null)));
    const chart = (title, unit, points, lines, goal) => timeChart(title, points, {unit, lines, goal,
      tips: points.map(q => [clock(q.second), [...lines.map(l => [l.label, q[l.tip || l.key] == null ? '—' : num(q[l.tip || l.key] / (l.scale || 1)) + unit, l.color]),
        ['ユーザー数', q.users + '人', USERS_COLOR]]])});
    return `<h3 class="usageName" style="margin:24px 0 8px">データプロダクト（${esc(a.product)}）</h3><div class="cols timeCharts">
      ${chart('到着の件数とユーザー数（件/秒）', '件/秒', p, [{key: 'arrived', label: '到着', color: '#1baf7a', fill: true}, {key: 'lost', label: '未着', color: '#d03b3b', fill: true}])}
      ${chart(`到達時間 p${a.percentile} とユーザー数（秒）`, '秒', timed, [{key: 'line', tip: 'valueMs', label: `到達時間 p${a.percentile}`, color: '#f47230', scale: 1000, fill: true}], a.sloSeconds)}</div>`;
  }).join('');
  return `<div class="mesh"><section style="margin-top:24px"><h2>データの到着</h2>${table(['データプロダクト', '確認した件数', '到着', '未着', '確認中', '到達時間', '未着の理由（最新）'], rows)}</section>${charts}</div>`;
}

async function running() {
  view.innerHTML = `<div><h1 id="title">実行状況</h1><div class="muted" id="sub"></div></div>
    <section id="controls" hidden><div id="manual"><div class="manualRow"><label for="now">人数を手動で変える</label><input id="now" type="number" min="1"><button id="apply">適用</button></div>
      <div class="actions"><button id="hold"></button>
      <span class="muted">保持中は、自動の増加が止まります</span></div></div>
      <div class="actions"><button class="primary" id="stop">停止</button></div></section>
    <div id="live"></div>`;
  let status = null;
  const control = body => guard(async () => { await api('/run/control', {method: 'POST', body}); await refresh(); });
  $('apply').onclick = () => control({users: Number($('now').value)})();
  $('hold').onclick = () => control({hold: !status.hold})();
  $('stop').onclick = () => control({stop: true})();
  const refresh = async () => {
    status = await api('/run');
    if (!$('live')) return;
    if (!status) { $('live').innerHTML = '<section>実行中のテストはありません。</section>'; return; }
    const last = status.series.at(-1) || {p95Ms: 0, rps: 0, errorPercent: 0};
    const limit = status.mode === 'limit';
    $('manual').hidden = limit;
    $('title').textContent = status.running ? (status.mode === 'spike' ? `実行中：${status.phase || '準備中'}` : limit ? (status.phase === '粗く探す' ? '実行中' : `実行中：${status.phase || '準備中'}`) : `実行中（負荷レベル ${status.stage}）`) : status.finished ? '終了しました' : '停止処理中';
    $('sub').textContent = `${status.scenarioName}　経過 ${clock(status.elapsedSeconds)}` + (limit && status.running && status.note ? `　${status.note}` : !limit && status.running && status.note ? `　${status.note}` : '') + (status.stopReason ? `　${status.stopReason}` : '');
    if (status.running && status.remainingSeconds != null) {
      const at = new Date(Date.now() + status.remainingSeconds * 1000).toLocaleTimeString('ja-JP', {hour: '2-digit', minute: '2-digit'});
      $('sub').textContent += status.remainingExact ? `　完了予定 ${at}（あと ${clock(status.remainingSeconds)}）`
        : `　完了の目安 ${at}ごろ（あと約 ${clock(status.remainingSeconds)}）`;
    }
    $('controls').hidden = !status.running;
    $('hold').textContent = status.hold ? '保持を解除' : 'この人数で保持';
    const card = (label, value, note, key) => `<div><div class="muted">${label}</div><div class="big" style="--em:${textEm(value)}">${value}</div><div class="muted">${note || ''}</div>${key ? spark(status.series.map(p => p[key])) : ''}</div>`;
    const goal = status.config.goalP95Seconds * 1000;
    const pn = status.config.percentile, pk = `p${pn}Ms`;
    $('live').innerHTML = `<section class="grid">
      ${card('現在の仮想ユーザー', status.users, `最大 ${status.maxUsers}人`, 'users')}
      ${limit ? '' : card('次に人数が増えるまで', status.running && !status.hold ? status.nextInSeconds + '秒' : '—')}
      ${card(`応答時間 p${pn}`, ((last[pk] || 0) / 1000).toFixed(2) + '秒', last[pk] > goal ? '<span class="ng">▲ 目標を超過</span>' : `目標 ${status.config.goalP95Seconds}秒`, pk)}
      ${card('処理件数', last.rps + '件/秒', '直近1秒', 'rps')}
      ${card('エラー率', last.errorPercent + '%', '', 'errorPercent')}
      ${status.lag == null ? '' : card('コンシューマーラグ', num(status.lag) + '件', status.lags.length < 2 ? '合計' : status.lags.map((l, i) => `${esc(l.name || '監視先 ' + (i + 1))} ${num(l.value)}件`).join('　'))}</section>
      <div style="margin-top:24px">${status.series.length ? loadCharts(status.series.map(p => ({...p, errorRps: p.rps * p.errorPercent / 100})),
        {goal: status.config.goalP95Seconds, pk, pn, requests: status.requests, failed: status.failed, pageViews: status.pageViews, runs: status.scenarioRuns})
        : '<section><p class="muted">最初の値を待っています…</p></section>'}</div>
      ${arrivalLive(status.arrivals || [])}
      ${status.monitors.length ? `<section style="margin-top:24px"><h2>監視中のPod</h2>${table(['対象', '役割', 'Pod数', 'CPU使用率', 'メモリ使用率', '再起動', '状態'], status.monitors.map(m => {
        const s = m.samples.at(-1) || {};
        const busy = s.cpuMax >= 90 || s.memoryMax >= 90;
        return [esc(m.name), roles[m.role], s.pods ?? '—', percent(s.cpuAvg, s.cpuMilli, 'm'), percent(s.memoryAvg, s.memoryMiB, 'MiB'), m.restarts + '回',
          m.error ? `<span class="ng">${esc(m.error)}</span>` : busy ? '<span class="ng">▲ 逼迫</span>' : m.samples.length ? '取得中' : '取得待ち'];
      }))}<p class="muted">クラスタの監視値は数十秒おきに更新されます。使用率は Pod に設定した上限を 100% とした値で、Pod が複数あるときは平均です。</p></section>
      ${usageCharts(status.monitors)}`
      : '<section style="margin-top:24px"><h2>監視中のPod</h2><p class="muted">監視するPodがありません。「監視Pod」で登録し、テスト実行の画面で選ぶと、Pod数・CPU・メモリ・再起動を表示します。</p></section>'}
      ${jvmResults(status.monitors)}
      ${diskResults({disks: status.disks})}
      ${Object.keys(status.errors).length ? `<section style="margin-top:24px"><h2>エラー</h2>${table(['内容', '件数'], Object.entries(status.errors).map(([k, v]) => [esc(k), v]))}</section>` : ''}
      ${status.finished ? `<div class="actions"><a class="button" href="#report/${status.id}">レポートを見る</a></div>` : ''}`;
    bindCharts($('live'));
    if (status.finished) { clearInterval(timer); }
  };
  await refresh();
  if (!status || !status.finished) timer = setInterval(() => refresh().catch(e => say(e.message)), 1000);
}

/* ---- レポート ---- */
async function reports() {
  const list = await api('/reports');
  view.innerHTML = `<h1>レポート</h1><section>${list.length ? `<p class="muted">2件を選ぶと比較できます。レポート名は、入力して「登録」か Enter で変えられます。</p>
    <div class="actions" style="margin:0 0 12px"><button type="button" id="cmp" disabled>選んだ2件を比較</button><button type="button" id="del" disabled>選んだレポートを削除</button></div>
    ${table(['選択', '開始日時', 'レポート名（空欄はシナリオ名）', '判定', '最大ユーザー数'], list.map(r => [
      `<input type="checkbox" class="pickReport" value="${r.id}" aria-label="${esc(reportName(r))} を選ぶ">`,
      `<a href="#report/${r.id}">${esc(new Date(r.startedAt).toLocaleString('ja-JP'))}</a>${r.scheduled ? ' <span class="byTimer">定期実行</span>' : ''}`,
      `<span class="rowName"><input type="text" maxlength="100" data-name="${r.id}" value="${esc(r.title || '')}" placeholder="${esc(r.scenarioName)}" aria-label="レポート名"><button type="button" data-save="${r.id}">登録</button></span>`,
      r.passed ? '<span class="good">✓ 合格</span>' : '<span class="bad">✕ 不合格</span>', r.maxUsers + '人']))}` : '<p class="muted">まだありません。</p>'}</section>`;
  if (!list.length) return;
  const picked = () => [...view.querySelectorAll('.pickReport:checked')].map(c => c.value);
  // 行のどこを押してもレポートを開く。選択の欄と、名前の入力・登録は除く
  view.querySelectorAll('.pickReport').forEach(box => {
    const row = box.closest('tr');
    row.classList.add('openRow');
    row.onclick = e => {
      if (e.target.closest('a, input, button') || e.target.closest('td') === row.cells[0] || getSelection().toString()) return;
      location.hash = 'report/' + box.value;
    };
  });
  view.querySelectorAll('[data-save]').forEach(button => {
    const input = view.querySelector(`[data-name="${button.dataset.save}"]`);
    // 一覧は描き直さないので、ほかの行の入力と選択は残る
    const save = guard(async () => {
      const saved = await api(`/reports/${button.dataset.save}/title`, {method: 'PUT', body: {title: input.value}});
      input.value = saved.title;
      button.textContent = '登録しました';
    });
    button.onclick = save;
    input.oninput = () => { button.textContent = '登録'; };
    input.onkeydown = e => { if (e.key === 'Enter' && !e.isComposing) save(); };
  });
  view.querySelectorAll('.pickReport').forEach(c => c.onchange = () => {
    $('cmp').disabled = picked().length !== 2;
    $('del').disabled = !picked().length;
  });
  // 一覧は新しい順なので、下の行が「前」になる
  $('cmp').onclick = () => { const [newer, older] = picked(); location.hash = `compare/${older}~${newer}`; };
  $('del').onclick = guard(async () => {
    const ids = picked();
    if (!confirm(`レポート ${ids.length}件を削除します。元に戻せません。よろしいですか？`)) return;
    for (const id of ids) await api('/reports/' + id, {method: 'DELETE'});
    await reports();
  });
}

/* 選んだ2件の比較。シナリオが違っても並べられる */
async function compare(pair) {
  const [a, b] = (pair || '').split('~');
  if (!a || !b) { location.hash = 'reports'; return; }
  const [base, r] = await Promise.all([api('/reports/' + encodeURIComponent(a)), api('/reports/' + encodeURIComponent(b))]);
  const same = base.scenarioName === r.scenarioName && base.baseUrl === r.baseUrl;
  view.innerHTML = `<div><h1>レポートの比較</h1></div><div class="actions" style="margin:0 0 12px"><a class="button" href="#reports">一覧に戻る</a></div>
    ${same ? '' : '<div class="alert">▲ シナリオか対象が違うレポートです。差は、内容の違いによる可能性があります。</div>'}
    ${compareHtml(r, base, changes(r, base), ['前', '後'])}`;
  bindCharts(view);
}

/* レポート画面からの削除。名前は一覧で変える */
function reportManage(r) {
  // 書き出しのボタンと同じ列の右端に置く
  view.querySelector('.actions').insertAdjacentHTML('beforeend', '<span class="manage"><a class="button" href="#reports">一覧に戻る</a><button type="button" id="rdel">このレポートを削除</button></span>');
  $('rdel').onclick = guard(async () => {
    if (!confirm('このレポートを削除します。元に戻せません。よろしいですか？')) return;
    await api('/reports/' + r.id, {method: 'DELETE'});
    location.hash = 'reports';
  });
}

/* データプロダクトの結果を OpenMetadata に書く。内容を見せてから、押したときだけ送る */
function catalogPanel(r) {
  if (!(r.products || []).length) return;
  const pane = view.querySelector('[data-pane="summary"]');
  pane.insertAdjacentHTML('beforeend', `<section class="mesh"><h2>カタログに反映（OpenMetadata）</h2>
    <p class="muted">同じ名前のデータプロダクトの、カスタムプロパティ loadTestResult に結果を書きます。トークンは環境変数 GANGI_SECRET_OPENMETADATA から読みます。</p>
    <label for="omUrl">OpenMetadata の URL（登録したドメイン）</label><input id="omUrl" placeholder="http://localhost:8088">
    <div class="actions"><button type="button" id="omShow">内容を確認</button><button type="button" id="omSend" disabled>カタログに反映</button></div>
    <div id="omResult" role="status"></div></section>`);
  const call = async send => {
    const list = await api(`/reports/${r.id}/catalog`, {method: 'POST', body: {url: $('omUrl').value.trim(), send}});
    $('omResult').innerHTML = list.map(e => `<p><b>${esc(e.product)}</b>　<span class="st ${e.ok ? 'st-ok' : 'st-ng'}">${esc(e.message)}</span></p><pre>${esc(e.text)}</pre>`).join('');
  };
  $('omUrl').oninput = () => { $('omSend').disabled = true; };
  $('omShow').onclick = guard(async () => { await call(false); $('omSend').disabled = false; });
  $('omSend').onclick = guard(async () => {
    if (confirm(`${$('omUrl').value.trim()} のデータプロダクトに書き込みます。よろしいですか？`)) await call(true);
  });
}

/* AI による評価。押したときだけ、レポートの内容を登録した接続先に送る */
function aiHtml(review) {
  const level = v => `<span class="st ${v === '高' ? 'st-ng' : v === '中' ? 'st-other' : 'st-ok'}">${esc(v || '—')}</span>`;
  return `<p class="aiText">${esc(review.evaluation)}</p>
    ${review.issues.length ? `<h3>問題点</h3>${table(['重要度', '問題点', '根拠'], review.issues.map(i => [level(i.severity), esc(i.title), esc(i.evidence)]))}` : ''}
    ${review.actions.length ? `<h3>次のアクション</h3>${table(['優先度', 'アクション', '手順', '確認できること'], review.actions.map(a => [level(a.priority), esc(a.title), esc(a.detail), esc(a.expected)]))}` : ''}
    <p class="muted">${esc(review.model)}　${esc(new Date(review.createdAt).toLocaleString('ja-JP'))}。AI の回答には誤りがありえます。数値はレポートで確かめてください。</p>`;
}

/* 社内システム向け。基準を超える待ち時間の人件費 */
async function waitingCostPanel(r) {
  const a = await api(`/reports/${r.id}/waiting-cost`);
  const pane = view.querySelector('[data-pane="loss"]');
  if (!pane) return;
  if (!a.rows.length) {
    pane.innerHTML = '<section><p class="muted">応答のあった負荷レベルがないため、試算できません。</p></section>';
    return;
  }
  const spike = r.config.mode === 'spike';
  const cell = x => x.lostHours == null ? '<span class="muted">操作回数が未入力</span>'
    : x.lostAmount == null ? `${x.lostHours}時間`
    : `<strong>${num(x.lostAmount)}円</strong><div class="muted">失う時間 ${x.lostHours}時間</div>`;
  const lossTable = rows => table([...(spike ? ['区分'] : []), 'ユーザー', '使った時間', '損失（1時間あたり）'], rows.map(x => [...(spike ? [esc(x.phase)] : []), x.users + '人',
    `${x.seconds}秒<div class="muted">${x.display ? '画面の表示時間' : '平均応答時間'}</div>`, cell(x)]));
  const slowest = a.rows.reduce((worst, x) => x.seconds > worst.seconds ? x : worst);
  pane.innerHTML = `<section id="abandonment"><h2>待ち時間による機会損失の試算（1時間あたり）</h2>
    <p class="muted">基準の ${a.baseSeconds}秒を超えた待ち時間は、すべて仕事が止まるとみなした試算です。上限に近い値で、実測ではありません。</p>
    <h3>一番遅かった負荷レベル</h3>${lossTable([slowest])}
    ${a.rows.length > 1 ? `<details><summary>すべての負荷レベル（${a.rows.length}件）</summary>${lossTable(a.rows)}</details>` : ''}
    <p class="muted">前提は<a href="#settings">設定</a>で変えられます。</p></section>`;
}

/* 応答の遅さによる離脱の試算。前提は設定画面で変える */
async function abandonmentPanel(r) {
  if (!window.gangiFeatures.lossEstimate) return;
  if (window.gangiFeatures.lossTarget === 'internal') return waitingCostPanel(r);
  const a = await api(`/reports/${r.id}/abandonment`);
  const pane = view.querySelector('[data-pane="loss"]');
  if (!pane) return;
  if (!a.rows.length) {
    pane.innerHTML = '<section><p class="muted">応答が1件も返っていないため、試算できません。</p></section>';
    return;
  }
  const orders = a.visitorsPerHour != null && a.buyPercent != null, amounts = orders && a.orderAmount != null;
  const spike = r.config.mode === 'spike';
  // 金額まで出せるときは、機会損失の金額を主な値にする
  const floor = c => c.atLeast ? '<div class="muted">10秒の値で計算（下限）</div>' : '';
  const cell = c => (amounts ? `<strong>${num(c.lostAmount)}円</strong><div class="muted">離脱率 ${c.percent}%</div><div class="muted">失う注文 ${num(c.lostOrders)}件</div>`
    : `${c.percent}%` + (orders ? `<div class="muted">失う注文 ${num(c.lostOrders)}件</div>` : '')) + floor(c);
  const lossTable = rows => table([...(spike ? ['区分'] : []), 'ユーザー', '使った時間', '中', '厳しめ'], rows.map(x => [...(spike ? [esc(x.phase)] : []), x.users + '人',
    `${x.seconds}秒<div class="muted">${x.display ? '画面の表示時間' : '平均応答時間'}</div>`, ...x.cases.map(cell)]));
  const slowest = a.rows.reduce((worst, x) => x.seconds > worst.seconds ? x : worst);
  pane.innerHTML = `<section id="abandonment"><h2>${amounts ? '遅さによる機会損失の試算（1時間あたり）' : '遅さによる離脱の試算'}</h2>
    <p class="muted">公開調査をもとに前提を置いた試算で、実測ではありません。多くの調査はページの読み込み時間が対象のため、リクエストごとの応答時間から出した値は、実際とずれます。</p>
    <h3>一番遅かった負荷レベル</h3>${lossTable([slowest])}
    ${a.rows.length > 1 ? `<details><summary>すべての負荷レベル（${a.rows.length}件）</summary>${lossTable(a.rows)}</details>` : ''}
    <p class="muted">速いときの離脱率を ${a.bouncePercent}% としています。${orders ? '失う注文と金額は、1時間あたりの値です。' : ''}${amounts ? '' : '機会損失の金額は、1時間の訪問数、購入率、注文単価を入力すると出ます。'}前提は<a href="#settings">設定</a>で変えられます。</p>
    <p class="muted">${a.customIncrease ? '中は設定で入力した増加率（10秒まで）' : '中は Google の調査（10秒まで。一部は二次情報）'}が元です。10秒を超える時間は、10秒の値で止めます。</p>
    <p class="muted">厳しめは、3秒まで Akamai の調査が元です。その先は、${a.allLeaveSeconds}秒で全員が離れるとする仮定です。</p></section>`;
}

/* 過去の似たテストとの傾向。AI を使わなくても表示する */
async function historyPanel(r) {
  const h = await api(`/reports/${r.id}/history`);
  const pane = view.querySelector('[data-pane="summary"]');
  if (!pane || !h.runs.length) return;
  const names = {comfortableUsers: ['快適に使える上限', '人', 1], responseMs: [`応答時間 p${h.percentile}`, '秒', 1000], errorPercent: ['エラー率', '%', 1],
    peakRps: ['最大の件数', '件/秒', 1], cpuMax: ['CPU使用率の最大', '%', 1], memoryMax: ['メモリ使用率の最大', '%', 1]};
  const show = (key, v) => v == null ? '—' : num(v / names[key][2]) + names[key][1];
  const judged = m => ({worse: '<span class="st st-ng">▼ 悪化</span>', better: '<span class="st st-ok">▲ 改善</span>', within: '<span class="st st-other">範囲内</span>'}[m.judgement] || 'データ不足')
    + (m.worsening ? '<div class="ng">続けて悪化</div>' : '');
  const match = {same: '条件も同じ', conditions: '同じシナリオ（条件が違う）', similar: '似たシナリオ'};
  pane.firstElementChild.insertAdjacentHTML('afterend', `<section id="history"><h2>過去の似たテストとの傾向</h2>
    <p class="muted">${h.comparable < 3 ? `条件が同じ過去のテストが ${h.comparable}回のため、傾向は判断しません（3回以上で判断します）。` : `条件が同じ過去の ${h.comparable}回と比べています。`}</p>
    ${h.comparable < 3 ? '' : table(['項目', '今回', '過去の中央値', '過去の範囲', '判断'], h.metrics.map(m =>
      [names[m.key][0], show(m.key, m.current), show(m.key, m.median), m.min == null ? '—' : `${show(m.key, m.min)} 〜 ${show(m.key, m.max)}`, judged(m)]))}
    <h3>比べたレポート</h3>${table(['開始日時', 'レポート名', '似ている点', '判定', '快適に使える上限', `応答時間 p${h.percentile}`], h.runs.map(x => [
      `<a href="#report/${x.id}">${esc(new Date(x.startedAt).toLocaleString('ja-JP'))}</a>`, esc(x.name),
      match[x.match] + (x.differs.length ? `<div class="muted">${x.differs.map(d => esc(d)).join('<br>')}</div>` : ''),
      x.passed ? '<span class="good">✓ 合格</span>' : '<span class="bad">✕ 不合格</span>', num(x.comfortableUsers) + '人', show('responseMs', x.responseMs)]))}</section>`);
}

async function aiPanel(r) {
  const pane = view.querySelector('[data-pane="summary"]');
  pane.firstElementChild.insertAdjacentHTML('afterend', `<section id="ai"><h2>AI評価</h2><div id="aiResult" role="status"></div>
    <div class="actions"><button type="button" class="primary" id="aiRun">AI で評価する</button><button type="button" id="aiInput">送る内容を確認</button></div>
    <div id="aiSent"></div></section>`);
  const box = $('aiResult'), run = $('aiRun');
  const show = review => { box.innerHTML = aiHtml(review); run.textContent = 'もう一度評価する'; };
  $('aiInput').onclick = guard(async () => {
    const res = await api(`/reports/${r.id}/ai`, {method: 'POST', body: {send: false}});
    $('aiSent').innerHTML = `<pre class="aiInput">${esc(res.input)}</pre>`;
  });
  run.onclick = guard(async () => {
    run.disabled = true;
    // 経過の秒数は読み上げの対象にしない
    box.innerHTML = '<p class="aiWait"><span class="spinner" aria-hidden="true"></span><span>評価しています。数分かかることがあります…</span><span class="muted" aria-hidden="true"></span></p>';
    const elapsed = box.querySelector('.aiWait .muted'), started = Date.now();
    const tick = () => { elapsed.textContent = `経過 ${Math.floor((Date.now() - started) / 1000)}秒`; };
    tick();
    const timer = setInterval(tick, 1000);
    try {
      show((await api(`/reports/${r.id}/ai`, {method: 'POST', body: {send: true}})).review);
    } catch (e) { box.innerHTML = ''; throw e; } finally { clearInterval(timer); run.disabled = false; }
  });
  const [config, saved] = await Promise.all([api('/ai'), api(`/reports/${r.id}/ai`)]);
  if (saved.review) show(saved.review);
  else if (!config.url) box.innerHTML = '<p class="muted">接続先が未登録です。<a href="#settings">設定</a>で登録してください。</p>';
}

async function report(id) {
  const get = key => api('/reports/' + encodeURIComponent(key));
  const [r, baselines] = await Promise.all([get(id), api(`/reports/${encodeURIComponent(id)}/baselines`)]);
  const exports = ['csv', 'html', 'junit'].map(f => `<a class="button" href="/api/reports/${r.id}/export?format=${f}">${f === 'junit' ? 'JUnit' : f.toUpperCase()}</a>`).join('');
  const picker = baselines.length ? `<label class="picker">比べるレポート <select id="base"><option value="">なし</option>${baselines.map(b =>
    `<option value="${b.id}">${esc(new Date(b.startedAt).toLocaleString('ja-JP'))}（${esc(b.title ? b.title + '、' : '')}上限 ${b.comfortableUsers}人）</option>`).join('')}</select></label>` : '';
  const show = async baseId => {
    const base = baseId ? await get(baseId) : null;
    view.innerHTML = reportHtml(r, exports + `<a class="button" href="#test/again-${r.id}">もう一度テスト</a>` + `<a class="button" href="#schedules/${r.id}">定期実行にする</a>` + picker, base);
    catalogPanel(r);
    await abandonmentPanel(r);
    await historyPanel(r);
    aiPanel(r);
    reportManage(r);
    bindTabs(view);
    if (!$('base')) return;
    $('base').value = baseId;
    $('base').onchange = guard(async () => {
      await show($('base').value);
      view.querySelector('[data-tab=compare]')?.click();
    });
  };
  await show('');
}

const routes = {dashboard, domains, scenarios, preview, edit, pods, test, running, report, reports, compare, settings, schedules};
const applyFeatures = async () => {
  const features = await api('/features');
  window.gangiFeatures = features;
  document.body.classList.toggle('no-mesh', !features.dataMesh);
  return features;
};
const route = guard(async () => {
  clearInterval(timer);
  await applyFeatures();
  const [name, id] = location.hash.slice(1).split('/');
  document.querySelectorAll('nav a').forEach(a => a.toggleAttribute('aria-current', a.getAttribute('href') === '#' + name));
  await (routes[name] || dashboard)(id);
});
window.onhashchange = route;
route();

/* Keycloak でログインしているときだけ、ログアウトを出す */
api('/me').then(me => {
  if (!me.user) return;
  $('logout').hidden = false;
  $('logout').title = me.user;
}).catch(() => {});

bellStart();
