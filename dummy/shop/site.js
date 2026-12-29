'use strict';
// 記録と負荷試験の練習用のダミー店。遅さとエラーは /admin で変えられる。
const http = require('node:http');
const crypto = require('node:crypto');

const PORT = Number(process.env.DUMMY_PORT || 8088);
// lagMs と lossPercent は、注文が利用側の API に届くまでの遅れと、届かない割合
const settings = {delayMs: 100, slots: 8, errorPercent: 0, lagMs: 2000, lossPercent: 0, badPercent: 0};
// OpenMetadata の代わり。データプロダクト orders だけがある
const catalog = {id: 'dp-orders', name: 'orders'};
const schema = {type: 'object', required: ['orderId', 'item', 'status'], properties: {orderId: {type: 'string'}, item: {type: 'string'}, status: {enum: ['ready']}}};
const items = [{id: 'D-100', name: '小型ドローン', price: 120}, {id: 'D-200', name: '撮影ドローン', price: 480}];
const orders = new Map();
const forms = new Set();
const waiting = [];
let busy = 0;
// ログインを試す Keycloak。指定したときだけ、ログインの要る画面と API を出す
const KEYCLOAK = process.env.KEYCLOAK_URL ? process.env.KEYCLOAK_URL + '/realms/gangi/protocol/openid-connect' : '';
const sessions = new Map();

// 同時に処理できる件数を制限して、人数を増やすと待ちが出るようにする
// 相手が待つのをやめた（接続を閉じた）分は処理しない。残すと、次のテストまで行列が続く
async function work(res) {
  while (busy >= settings.slots) await new Promise(r => waiting.push(r));
  if (res.destroyed) {
    waiting.shift()?.();
    return false;
  }
  busy++;
  await new Promise(r => setTimeout(r, settings.delayMs * (0.6 + Math.random() * 0.8)));
  busy--;
  waiting.shift()?.();
  return !res.destroyed;
}

// 書体は Keycloak のログイン画面と同じ Red Hat。ファイルは Keycloak から中継し、無いときは代わりの書体になる
const FONT_FILES = {text: 'RedHatText/RedHatText-Regular', medium: 'RedHatText/RedHatText-Medium', display: 'RedHatDisplay/RedHatDisplay-Medium'};
const FONTS = [['RedHatText', 400, 'text'], ['RedHatText', 500, 'medium'], ['RedHatDisplay', 500, 'display']]
  .map(([family, weight, name]) => `@font-face{font-family:${family};font-weight:${weight};font-display:swap;src:url(/fonts/${name}.woff2) format("woff2")}`).join('');
let fontBase;

async function font(res, name) {
  // Keycloak の静的ファイルは版ごとの場所にあるので、ログイン画面から読み取る
  if (!fontBase) {
    const login = await (await fetch(`${KEYCLOAK}/auth?client_id=gangi-dummy&response_type=code&redirect_uri=${encodeURIComponent('http://localhost:8088/callback')}`)).text();
    fontBase = /\/resources\/[\w.-]+\//.exec(login)?.[0];
  }
  const found = fontBase && await fetch(new URL(`${fontBase}common/keycloak/vendor/patternfly-v5/assets/fonts/${FONT_FILES[name]}.woff2`, KEYCLOAK));
  if (!found?.ok) {
    res.writeHead(404);
    return res.end();
  }
  res.writeHead(200, {'Content-Type': 'font/woff2', 'Cache-Control': 'max-age=86400'});
  res.end(Buffer.from(await found.arrayBuffer()));
}

const esc = v => String(v).replace(/[&<>"]/g, c => ({'&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;'}[c]));
const page = (title, body) => `<!doctype html><html lang="ja"><meta charset="utf-8"><title>${title}</title>
<style>${FONTS}body{font:18px/1.6 RedHatText,helvetica,arial,sans-serif;max-width:640px;margin:32px auto;padding:0 16px}h1{font-family:RedHatDisplay,helvetica,arial,sans-serif;font-weight:500}input,select,button{font:inherit;padding:6px 10px;margin:4px 0}</style>
<p><a href="/">ダミー店</a>　<a href="/admin">遅さとエラーの設定</a></p><h1>${title}</h1>${body}</html>`;

function send(res, status, html, headers = {}) {
  res.writeHead(status, {'Content-Type': 'text/html; charset=utf-8', ...headers});
  res.end(html);
}

async function form(req) {
  let body = '';
  for await (const chunk of req) {
    body += chunk;
    if (body.length > 10_000) throw new Error('too large');
  }
  return new URLSearchParams(body);
}

/* Keycloak でログインする画面と API。処理したら true */
async function secure(req, res, pathname, json) {
  // API: アクセストークンを Keycloak に確かめてから返す
  if (pathname === '/secure/api/profile') {
    const authorization = req.headers.authorization;
    const info = authorization ? await fetch(KEYCLOAK + '/userinfo', {headers: {authorization}}) : null;
    if (!info?.ok) json(401, {error: 'unauthorized'});
    else json(200, {user: (await info.json()).preferred_username, status: 'ok'});
    return true;
  }
  // 画面: Keycloak から戻ったら、コードをトークンに換えてセッションを作る
  const redirect = `http://${req.headers.host}/callback`;
  if (pathname === '/callback') {
    const code = new URL(req.url, 'http://dummy').searchParams.get('code') || '';
    const token = await fetch(KEYCLOAK + '/token', {method: 'POST',
      body: new URLSearchParams({grant_type: 'authorization_code', client_id: 'gangi-dummy', code, redirect_uri: redirect})});
    if (!token.ok) {
      send(res, 401, page('ログインできません', '<p>認可コードが無効です。</p>'));
      return true;
    }
    const id = crypto.randomUUID();
    // ログアウトのときに Keycloak へ渡すので、ID トークンを覚える
    sessions.set(id, (await token.json()).id_token);
    if (sessions.size > 100_000) sessions.delete(sessions.keys().next().value);
    send(res, 302, '', {Location: '/mypage', 'Set-Cookie': `dummy_session=${id}; Path=/; HttpOnly`});
    return true;
  }
  const id = /(?:^|; )dummy_session=([^;]+)/.exec(req.headers.cookie || '')?.[1];
  if (pathname === '/logout') {
    const hint = sessions.get(id);
    sessions.delete(id);
    const back = encodeURIComponent(`http://${req.headers.host}/`);
    send(res, 302, '', {'Set-Cookie': 'dummy_session=; Path=/; Max-Age=0',
      Location: hint ? `${KEYCLOAK}/logout?id_token_hint=${hint}&post_logout_redirect_uri=${back}` : '/'});
    return true;
  }
  if (pathname === '/mypage') {
    if (sessions.has(id)) send(res, 200, page('マイページ', '<p>ログインしています。</p><p><a href="/logout">ログアウト</a></p>'));
    else send(res, 302, '', {Location: `${KEYCLOAK}/auth?client_id=gangi-dummy&response_type=code&scope=openid&redirect_uri=${encodeURIComponent(redirect)}`});
    return true;
  }
  return false;
}

http.createServer(async (req, res) => {
  try {
    const {pathname} = new URL(req.url, 'http://dummy');
    if (pathname === '/admin') {
      // 他のサイトから設定を変えられないようにする
      if (req.method === 'POST' && (!req.headers.origin || new URL(req.headers.origin).host === req.headers.host)) {
        const data = await form(req);
        for (const [key, min, max] of [['delayMs', 0, 10000], ['slots', 1, 1000], ['errorPercent', 0, 100], ['lagMs', 0, 120000], ['lossPercent', 0, 100], ['badPercent', 0, 100]]) {
          const value = Number(data.get(key));
          if (data.has(key) && value >= min && value <= max) settings[key] = value;
        }
      }
      const field = (label, key) => `<p>${label} <input name="${key}" type="number" value="${settings[key]}"></p>`;
      return send(res, 200, page('遅さとエラーの設定', `<form method="post">${field('1件の処理時間（ミリ秒）', 'delayMs')}
        ${field('同時に処理できる件数', 'slots')}${field('注文が失敗する割合（%）', 'errorPercent')}
        ${field('注文がデータ API に届くまでの時間（ミリ秒）', 'lagMs')}${field('データ API に届かない割合（%）', 'lossPercent')}${field('契約に違反するデータの割合（%）', 'badPercent')}<button>変更</button></form>`));
    }
    const json = (status, value) => {
      res.writeHead(status, {'Content-Type': 'application/json; charset=utf-8'});
      res.end(JSON.stringify(value));
    };
    if (req.method === 'GET' && pathname === '/api/schema/order') return json(200, schema);
    // Kafka Exporter の代わり。まだ利用側に届いていない注文の数をラグとする
    if (req.method === 'GET' && pathname === '/metrics') {
      let waitingOrders = 0;
      for (const o of orders.values()) if (o.visibleAt > Date.now() && o.visibleAt !== Infinity) waitingOrders++;
      res.writeHead(200, {'Content-Type': 'text/plain'});
      return res.end(`kafka_consumergroup_lag{consumergroup="orders-api",topic="orders-in",partition="0"} ${waitingOrders}\n`);
    }
    // LLM（OpenAI 互換 API）の代わり。内容は受け取った数値を並べるだけ
    if (req.method === 'GET' && pathname === '/v1/models') return json(200, {data: [{id: 'qwen4-35b-a3b'}]});
    if (req.method === 'POST' && pathname === '/v1/chat/completions') {
      let text = '';
      for await (const chunk of req) text += chunk;
      const report = JSON.parse(JSON.parse(text).messages[1].content);
      const content = JSON.stringify({
        evaluation: `これはダミーの回答です。判定は${report.passed ? '合格' : '不合格'}、快適に使える上限は${report.comfortableUsers}人です。`,
        issues: [{severity: '中', title: '監視の値が無いため、原因を特定できない', evidence: `監視対象 ${report.monitors.length}件`}],
        actions: [{priority: '高', title: '監視Podを登録して再実行する', detail: '監視Podの画面で対象を登録し、同じ条件で実行する', expected: 'CPU とメモリの余裕'}],
      });
      return json(200, {choices: [{message: {role: 'assistant', content}}]});
    }
    // Prometheus の代わり。注文が増えるほど PVC の使用率が上がる
    if (req.method === 'GET' && pathname === '/api/v1/query') {
      const query = new URL(req.url, 'http://dummy').searchParams.get('query') || '';
      const vector = rows => json(200, {status: 'success', data: {resultType: 'vector',
        result: rows.map(([metric, value]) => ({metric, value: [Date.now() / 1000, String(value)]}))}});
      if (query.includes('kubelet_volume_stats')) return vector([[{persistentvolumeclaim: 'orders-db-data'}, Math.min(99, 40 + orders.size / 50)]]);
      const bytes = (query.includes('writes') ? 800_000 : 200_000) * (1 + busy);
      return vector([[{pod: 'orders-db-0'}, bytes]]);
    }
    if (pathname.startsWith('/api/v1/dataProducts/')) {
      if (!req.headers.authorization) return json(401, {error: 'unauthorized'});
      if (req.method === 'GET' && pathname === '/api/v1/dataProducts/name/orders') return json(200, catalog);
      if (req.method === 'PATCH' && pathname === '/api/v1/dataProducts/' + catalog.id) {
        let body = '';
        for await (const chunk of req) body += chunk;
        for (const op of JSON.parse(body)) {
          if (op.path === '/extension') catalog.extension = op.value;
          else catalog.extension[op.path.slice('/extension/'.length)] = op.value;
        }
        return json(200, catalog);
      }
      return json(404, {error: 'not found'});
    }
    // 途中の地点を模した API（拠点 B に届いた状態）
    if (req.method === 'GET' && pathname.startsWith('/api/stages/b/')) {
      const found = orders.get(pathname.slice('/api/stages/b/orders/'.length));
      return found && found.halfAt <= Date.now() ? json(200, {site: 'B', status: 'ready'}) : json(404, {error: 'not found'});
    }
    // データプロダクトの利用側を模した API。確認の問い合わせは、処理枠を使わない
    if (req.method === 'GET' && pathname.startsWith('/api/orders/')) {
      const orderId = pathname.slice(12);
      const found = orders.get(orderId);
      const ready = found && found.visibleAt <= Date.now();
      if (!ready) return json(404, {error: 'not found'});
      // 違反するデータは、item が無い
      return json(200, found.bad ? {orderId, status: 'ready'} : {orderId, item: found.item, status: 'ready'});
    }
    const wanted = /^\/fonts\/(text|medium|display)\.woff2$/.exec(pathname)?.[1];
    if (wanted && KEYCLOAK) return await font(res, wanted);
    if (!await work(res)) return;
    if (KEYCLOAK && await secure(req, res, pathname, json)) return;
    if (req.method === 'GET' && pathname === '/') {
      const formId = 'f' + crypto.randomInt(1e8, 1e9);
      forms.add(formId);
      if (forms.size > 100_000) forms.delete(forms.values().next().value);
      return send(res, 200, page('ダミー店', `<form method="post" action="/order">
        <input type="hidden" name="formId" value="${formId}">
        <p>商品 <select name="item">${items.map(i => `<option value="${i.id}">${i.name}（$${i.price}）</option>`).join('')}</select></p>
        <p>お名前 <input name="name" required></p><button>注文する</button></form>`));
    }
    if (req.method === 'POST' && pathname === '/order') {
      const data = await form(req);
      if (!forms.delete(data.get('formId'))) return send(res, 400, page('注文できません', '<p>画面を開き直してください。</p>'));
      if (Math.random() * 100 < settings.errorPercent) return send(res, 503, page('混み合っています', '<p>注文に失敗しました。</p>'));
      const orderId = String(crypto.randomInt(1e8, 1e9));
      const delay = settings.lagMs * (0.6 + Math.random() * 0.8);
      const lost = Math.random() * 100 < settings.lossPercent;
      orders.set(orderId, {item: data.get('item'), name: data.get('name'), bad: Math.random() * 100 < settings.badPercent,
        halfAt: Date.now() + delay * 0.3, visibleAt: lost ? Infinity : Date.now() + delay});
      if (orders.size > 100_000) orders.delete(orders.keys().next().value);
      return send(res, 201, page('注文を受け付けました', `<p>注文番号 <a href="/order/${orderId}">${orderId}</a></p>`),
        {Location: '/order/' + orderId});
    }
    const order = pathname.startsWith('/order/') && orders.get(pathname.slice(7));
    if (req.method === 'GET' && order) {
      return send(res, 200, page('注文の状況', `<p>${esc(order.name)} 様　商品 ${esc(order.item)}　準備中です。</p>`));
    }
    send(res, 404, page('ページがありません', ''));
  } catch (e) {
    send(res, 400, page('エラー', ''));
  }
}).listen(PORT, '0.0.0.0', () => console.log('dummy shop on ' + PORT));
