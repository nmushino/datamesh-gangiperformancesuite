'use strict';
// 記録用ブラウザの操作。npx playwright codegen --save-har と同じ recordHar で通信を保存する。
const http = require('node:http');
const fs = require('node:fs');
const path = require('node:path');
const {spawn} = require('node:child_process');
const {chromium} = require('playwright');
const {replay} = require('./replay');
const {measure} = require('./measure');
const {record, replayActions, label} = require('./actions');

const HOST = process.env.RECORDER_HOST || '127.0.0.1';
const PORT = Number(process.env.RECORDER_PORT || 8090);
const VNC_PORT = 5900;
const HAR = '/tmp/gangi-record/record.har';
const NOVNC = '/usr/share/novnc'; // Ubuntu の novnc パッケージ (ES モジュール)
const MAX_MILLIS = 15 * 60 * 1000;

let session = null;
let busy = false;
let measuring = false;

const sleep = ms => new Promise(r => setTimeout(r, ms));
const allowed = (host, list) => list.some(a => a.startsWith('*.') ? host.endsWith(a.slice(1)) : host === a);

async function start({url, allowedHosts, steps, actions}) {
  const hosts = (allowedHosts || []).map(h => h.trim().toLowerCase());
  if (!/^https?:\/\//.test(url || '') || !allowed(new URL(url).hostname, hosts)) throw new Error('許可されていないURLです');
  fs.rmSync(path.dirname(HAR), {recursive: true, force: true});
  fs.mkdirSync(path.dirname(HAR), {recursive: true, mode: 0o700});
  // steps があれば、記録ではなく画面での再生
  if (steps && !steps.every(step => allowed(new URL(step.url.replace(/\$\{[^}]*}/g, 'x'), step.base).hostname, hosts))) throw new Error('許可されていないURLです');
  const names = actions ? actions.map(label) : steps?.map(t => t.name);
  const s = {url, processes: [], progress: names ? {done: false, steps: names.map(name => ({name, state: '待ち'}))} : null,
    results: [], actions: []};
  try {
    const xvfb = spawn('Xvfb', [':99', '-screen', '0', '1280x800x24', '-nolisten', 'tcp'], {stdio: 'ignore'});
    s.processes.push(xvfb);
    for (let i = 0; i < 50 && !fs.existsSync('/tmp/.X11-unix/X99'); i++) await sleep(100);
    const vncArgs = ['-display', ':99', '-rfbport', String(VNC_PORT), '-forever', '-shared', '-nopw', '-quiet', '-noxdamage', '-add_keysyms'];
    if (HOST === '127.0.0.1') vncArgs.push('-localhost');
    s.processes.push(spawn('x11vnc', vncArgs, {stdio: 'ignore'}));
    s.browser = await chromium.launch({headless: false, env: {...process.env, DISPLAY: ':99'},
      args: ['--window-position=0,0', '--window-size=1280,800']});
    s.context = await s.browser.newContext({viewport: null, locale: 'ja-JP', ...(names ? {} : {recordHar: {path: HAR, content: 'embed'}})});
    // 許可していないホストへの画面遷移は止める（画面が読み込む部品は通す）
    await s.context.route('**/*', route => {
      const request = route.request();
      if (request.isNavigationRequest() && !allowed(new URL(request.url()).hostname, hosts)) return route.abort();
      return route.continue();
    });
    // 記録中の確認ダイアログは、画面に出したままにして利用者が選ぶ（指定が無いと自動で「キャンセル」になる）
    if (!names) {
      s.context.on('dialog', () => {});
      await record(s.context, s.actions);
    }
    const page = await s.context.newPage();
    const failed = () => { s.progress.done = true; };
    if (actions) replayActions(page, url, actions, s.progress, s.results).catch(failed);
    else if (steps) replay(page, steps, s.progress, s.results).catch(failed);
    else page.goto(url).catch(() => {});
    s.timer = setTimeout(() => finish(false).catch(() => {}), MAX_MILLIS);
    session = s;
  } catch (e) {
    await dispose(s);
    throw e;
  }
}

async function dispose(s) {
  clearTimeout(s.timer);
  await s.context?.close().catch(() => {});
  await s.browser?.close().catch(() => {});
  s.processes.forEach(p => p.kill('SIGTERM'));
  await sleep(300);
  fs.rmSync('/tmp/.X99-lock', {force: true});
  fs.rmSync('/tmp/.X11-unix/X99', {force: true});
}

/** context を閉じると HAR が書き出される。パスワードが残るので、返したら消す。 */
async function finish(keep) {
  const s = session;
  if (!s) throw new Error('記録していません');
  session = null;
  clearTimeout(s.timer);
  let har = null;
  try {
    await s.context.close();
    if (keep) {
      // 画面の操作は、HAR の独自の項目に入れて返す
      const saved = JSON.parse(fs.readFileSync(HAR, 'utf8'));
      saved.log._actions = s.actions;
      har = JSON.stringify(saved);
    }
  } finally {
    await dispose(s);
    fs.rmSync(path.dirname(HAR), {recursive: true, force: true});
  }
  return har;
}

const send = (res, status, body, type = 'application/json') => {
  res.writeHead(status, {'Content-Type': type});
  res.end(body);
};

http.createServer(async (req, res) => {
  const {pathname} = new URL(req.url, 'http://recorder');
  if (req.method === 'GET' && pathname === '/status') {
    return send(res, 200, JSON.stringify({recording: !!session && !session.progress, url: session?.url || null,
      replay: session?.progress || null}));
  }
  // 再生で送った内容には認証情報が入りうるので、独自ヘッダーを必須にする
  if (req.method === 'GET' && pathname === '/result' && req.headers['x-recorder']) {
    return send(res, 200, JSON.stringify({done: !!session?.progress?.done, steps: session?.results || []}));
  }
  if (req.method === 'GET' && pathname.startsWith('/novnc/')) {
    const file = path.normalize(path.join(NOVNC, pathname.slice(7)));
    if (!file.startsWith(NOVNC + path.sep) || !file.endsWith('.js') || !fs.existsSync(file)) return send(res, 404, '{}');
    return send(res, 200, fs.readFileSync(file), 'text/javascript');
  }
  // 独自ヘッダーが無い更新は受けない（記録中の画面から呼ばれないように）
  if (req.method !== 'POST' || !req.headers['x-recorder']) return send(res, 404, '{}');
  // 表示時間の測定は、記録や再生とは別の画面を出さないブラウザで行うので、同時に使える
  if (pathname === '/measure') {
    if (measuring) return send(res, 409, JSON.stringify({message: '測定中です'}));
    measuring = true;
    try {
      let body = '';
      for await (const chunk of req) body += chunk;
      const {allowedHosts, steps} = JSON.parse(body);
      const hosts = (allowedHosts || []).map(h => h.trim().toLowerCase());
      if (!steps.every(step => allowed(new URL(step.url.replace(/\$\{[^}]*}/g, 'x'), step.base).hostname, hosts))) throw new Error('許可されていないURLです');
      send(res, 200, JSON.stringify({steps: await measure({steps, allowed: host => allowed(host, hosts)})}));
    } catch (e) {
      send(res, 500, JSON.stringify({message: String(e.message || e).split('\n')[0]}));
    } finally {
      measuring = false;
    }
    return;
  }
  if (busy) return send(res, 409, JSON.stringify({message: '処理中です'}));
  busy = true;
  try {
    let body = '';
    for await (const chunk of req) body += chunk;
    if (pathname === '/start') {
      // 見終わった再生は閉じて、次を始める
      if (session?.progress?.done) await finish(false);
      if (session) return send(res, 409, JSON.stringify({message: '記録用ブラウザは使用中です（記録中か、再生中です）'}));
      await start(JSON.parse(body));
      send(res, 200, '{}');
    } else if (pathname === '/stop') {
      if (session?.progress) return send(res, 409, JSON.stringify({message: '記録していません'}));
      send(res, 200, await finish(true));
    } else if (pathname === '/cancel') {
      if (session) await finish(false);
      send(res, 200, '{}');
    } else {
      send(res, 404, '{}');
    }
  } catch (e) {
    send(res, 500, JSON.stringify({message: String(e.message || e).split('\n')[0]}));
  } finally {
    busy = false;
  }
}).listen(PORT, HOST, () => console.log(`recorder listening on ${HOST}:${PORT}`));
