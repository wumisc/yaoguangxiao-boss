/* 姚广孝 BOSS · WebUI 桥接层靶场（Node + 假 DOM + 假 ksu） */
const fs = require('fs');
const vm = require('vm');
const path = require('path');

const APP_CANDIDATES = [
  path.join(__dirname, '../../姚广孝BOSS/webroot/app.js'),
  path.join(__dirname, '../../webroot/app.js')
];
const APP = APP_CANDIDATES.find(p => fs.existsSync(p)) || APP_CANDIDATES[0];
const SRC = fs.readFileSync(APP, 'utf8');

function makeEl(id) {
  let _html = '';
  const el = {
    id, textContent: '', innerHTML: '', className: '', value: '', children: [], _cls: new Set(),
    attrs: {}, listeners: {},
    classList: {
      add: c => el._cls.add(c), remove: c => el._cls.delete(c),
      toggle: (c, on) => (on === undefined ? (el._cls.has(c) ? el._cls.delete(c) : el._cls.add(c)) : (on ? el._cls.add(c) : el._cls.delete(c))),
      contains: c => el._cls.has(c)
    },
    appendChild(k) { el.children.push(k); return k; },
    addEventListener(t, f) { (el.listeners[t] = el.listeners[t] || []).push(f); },
    getAttribute(n) { return el.attrs[n]; },
    remove() { el.removed = true; },
    click() { (el.listeners.click || []).forEach(f => f({})); }
  };
  Object.defineProperty(el, 'innerHTML', {
    get() { return _html; },
    set(v) { _html = v; if (v === '') el.children.length = 0; }
  });
  return el;
}

function makeEnv(ksuFactory, shell) {
  const els = {};
  const body = makeEl('body');
  const actions = ['reload', 'status', 'logs', 'restore'].map(a => { const e = makeEl('act-' + a); e.attrs['data-act'] = a; return e; });
  const doc = {
    readyState: 'complete',
    body,
    getElementById(id) { if (!els[id]) els[id] = makeEl(id); return els[id]; },
    createElement() { return makeEl('new'); },
    querySelectorAll(sel) { return sel === '[data-act]' ? actions : []; },
    addEventListener() {}
  };
  const cmds = [];
  const hist = [];
  // 还原 index.html 的初始态：诊断条默认隐藏
  els.errorBar = makeEl('errorBar');
  els.errorBar._cls.add('hidden');
  const ksuObj = ksuFactory(cmds, hist);
  const ctx = {
    document: doc, navigator: {}, location: { href: 'ksu://webui' },
    setTimeout, clearTimeout, setInterval, clearInterval, Promise, console, JSON, String, Object, Array, Date,
    requestAnimationFrame: cb => setTimeout(cb, 0), els, cmds, shell
  };
  ctx.window = ctx;
  ctx.window.document = doc;
  ctx.window.ksu = ksuObj;
  ctx.ksu = ksuObj;
  vm.createContext(ctx);
  vm.runInContext(SRC, ctx, { filename: 'app.js' });
  return ctx;
}

const sleep = ms => new Promise(r => setTimeout(r, ms));
let pass = 0, fail = 0;
const ok = n => { pass++; console.log('PASS  ' + n); };
const bad = (n, got) => { fail++; console.log('FAIL  ' + n + ' | 实际=' + got); };
const eq = (n, got, want) => (String(got) === String(want) ? ok(n) : bad(n, got));

function fakeYgb(state) {
  return (cmd) => {
    if (/echo YGB_READY/.test(cmd)) return 'YGB_READY\n';
    if (/for d in/.test(cmd)) return 'YGB_DIR=/data/adb/modules/yaoguangxiao_boss\n';
    if (/module\.prop/.test(cmd)) return 'version=v1.8.7\n';
    const status = () => ({
      schema: 2, link: 2, state: state.on, mounted: state.on === 'on' ? 'yes' : 'no',
      rules: state.on === 'on' ? state.rules : 0, base: state.base,
      boost: state.on === 'on' ? state.boost : 0, boostOn: state.boostOn,
      custom: 0, white: 97, learned: 3, cand: 2, learnAuto: 0,
      learnEnabled: state.learnEnabled === undefined ? 1 : (state.learnEnabled ? 1 : 0),
      diag: state.diag === undefined ? 1 : (state.diag ? 1 : 0),
      probe: state.probe === undefined ? 1 : state.probe,
      deep: state.deep === undefined ? 1 : state.deep,
      importAuto: 1,
      appReady: state.appReady || 0,
      appRunning: state.appRunning || 0,
      appFresh: state.appFresh === undefined ? 1 : state.appFresh,
      appAge: state.appAge === undefined ? 1 : state.appAge,
      appVersion: state.appVersion || '0.4.0-m15',
      reqPending: state.reqPending || 0,
      queue: state.queue || 0,
      lastImport: state.lastImport || '-',
      lastImportOk: state.lastImportOk === undefined ? 1 : state.lastImportOk,
      lastAttemptAt: 0,
      moduleVersion: 'v1.8.7',
      moduleTotal: 3,
      moduleNew: 0,
      moduleAt: 1764300000,
      moduleMounted: true,
      moduleAutoApply: false
    });
    if (/ui-status; echo __YGB_LIST__/.test(cmd)) {
      return JSON.stringify(status()) + '\n__YGB_LIST__\nad.test.com\n__YGB_WHITE__\n# 白名单\n__YGB_CAND__\nadx.test.com\t2\tcom.a com.b\n';
    }
    if (/ui-status/.test(cmd)) return JSON.stringify(status()) + '\n';
    if (/\slist$/.test(cmd)) return 'ad.test.com\n';
    if (/learn-cand/.test(cmd)) return 'adx.test.com\t2\tcom.a com.b\n';
    if (/\swhite$/.test(cmd)) return '# 白名单\n';
    if (/learn-master-off/.test(cmd)) { state.learnEnabled = false; return 'OK 姚广孝学习总开关已关\n'; }
    if (/learn-master-on/.test(cmd)) { state.learnEnabled = true; return 'OK 姚广孝学习总开关已开\n'; }
    if (/diag-off/.test(cmd)) { state.diag = false; return 'OK 姚广孝诊断已关\n'; }
    if (/diag-on/.test(cmd)) { state.diag = true; return 'OK 姚广孝诊断已开\n'; }
    if (/\soff$/.test(cmd)) { state.on = 'off'; return 'OK 拦截已暂停\n'; }
    if (/\son$/.test(cmd)) { state.on = 'on'; return 'OK 拦截已开启\n'; }
    if (/boost-off/.test(cmd)) { state.boostOn = 0; state.boost = 0; return 'OK\n'; }
    if (/boost-on/.test(cmd)) { state.boostOn = 1; state.boost = state.b0; return 'OK\n'; }
    if (/sync-learn/.test(cmd)) return 'OK 导入完成：新增 1 条\nOK hosts 已重新生成并挂载\n';
    if (/import-learn/.test(cmd)) return 'OK 导入完成：新增 1 条\n';
    if (/learn-now/.test(cmd)) return 'OK 已写入学习请求\n';
    return 'OK\n';
  };
}

(async () => {
  // 场景 1：回调式桥接
  {
    const st = { on: 'on', boostOn: 1, base: 251, b0: 9181, rules: 9432, boost: 9181 };
    const ctx = makeEnv((cmds, hist) => ({
      exec(cmd, cb) { cmds.push(cmd); hist.push(cmd); const out = fakeYgb(st)(cmd); if (cb) setTimeout(() => cb(0, out, ''), 10); },
      toast() {}
    }));
    await sleep(1400);
    eq('S1 回调桥接 规则数上屏', ctx.els.stRules && ctx.els.stRules.textContent, '9432');
    eq('S1 已移除 SM 开关逻辑', /smToggle|stSm/.test(SRC), 'false');
    eq('S1 已移除 SM 命令分支', /sm-on|sm-off/.test(SRC), 'false');
    eq('S1 回调桥接 状态胶囊', ctx.els.statePill && ctx.els.statePill.textContent, '拦截生效中');
    eq('S1 回调桥接 诊断条隐藏', ctx.els.errorBar._cls.has('hidden'), 'true');
    eq('S1 学习卡显示确认数', ctx.els.learnHint && ctx.els.learnHint.textContent.indexOf('已确认 3 条') >= 0, 'true');
    eq('S1 学习候选上屏', ctx.els.learnList && ctx.els.learnList.children.length, '1');
    eq('S1 单次 bundle 刷新', ctx.cmds.some(c => c.indexOf('__YGB_LIST__') >= 0), 'true');
  }

  // 场景 1b：复合命令只回传最后一段（部分 KSU 版本的 ksu.exec 行为）
  {
    const st = { on: 'on', boostOn: 1, base: 251, b0: 9181, rules: 9432, boost: 9181 };
    const ctx = makeEnv((cmds) => ({
      exec(cmd, cb) {
        cmds.push(cmd);
        const full = fakeYgb(st)(cmd);
        const out = cmd.indexOf('__YGB_LIST__') >= 0 ? 'adx.test.com\t2\tcom.a com.b\n' : full;
        return Promise.resolve(out);
      }
    }));
    await sleep(1400);
    eq('S1b 复合命令缺标记时回退逐条', ctx.cmds.some(c => /ui-status$/.test(c.trim())), 'true');
    eq('S1b 回退后规则数上屏', ctx.els.stRules && ctx.els.stRules.textContent, '9432');
    eq('S1b 回退后不报状态失败', ctx.els.errorBar._cls.has('hidden'), 'true');
    eq('S1b 回退后候选上屏', ctx.els.learnList && ctx.els.learnList.children.length, '1');
  }

  // 场景 2：Promise 式桥接（exec 带 cb 时不回调，只返回 Promise）
  {
    const st = { on: 'on', boostOn: 1, base: 251, b0: 9181, rules: 9432, boost: 9181 };
    const ctx = makeEnv((cmds) => ({
      exec(cmd, cb) { cmds.push(cmd); const out = fakeYgb(st)(cmd); if (cb) return; return Promise.resolve(out); }
    }));
    await sleep(3700);
    eq('S2 Promise 桥接 规则数上屏', ctx.els.stRules && ctx.els.stRules.textContent, '9432');
    eq('S2 Promise 桥接 状态胶囊', ctx.els.statePill && ctx.els.statePill.textContent, '拦截生效中');
  }

  // 场景 3：无 ksu
  {
    const ctx = makeEnv(() => undefined);
    await sleep(1400);
    eq('S3 无桥接 诊断条可见', ctx.els.errorBar._cls.has('hidden'), 'false');
    eq('S3 无桥接 胶囊失败', ctx.els.statePill && ctx.els.statePill.textContent, '连接失败');
    const all = ctx.els.errorBar.children.map(c => c.textContent || '').join('\n');
    eq('S3 诊断含 window.ksu', all.indexOf('window.ksu: 不存在') >= 0, 'true');
  }

  // 场景 4：点击开关下发命令
  {
    const st = { on: 'on', boostOn: 1, base: 251, b0: 9181, rules: 9432, boost: 9181 };
    const ctx = makeEnv((cmds) => ({
      exec(cmd, cb) { cmds.push(cmd); const out = fakeYgb(st)(cmd); if (cb) setTimeout(() => cb(0, out, ''), 10); }
    }));
    await sleep(1200);
    ctx.els.toggle.click();
    await sleep(900);
    eq('S4 总开关下发 off', ctx.cmds.some(c => /ygb off$/.test(c.trim())), 'true');
    eq('S4 关闭后胶囊', ctx.els.statePill.textContent, '已暂停');
    eq('S4 关闭后生效数归零', ctx.els.stRules.textContent, '0');
    eq('S4 关闭后提示停用', ctx.els.mountHint.textContent.indexOf('全部规则停用') >= 0, 'true');
    eq('S4 关闭后增强开关置灰', ctx.els.boostToggle.disabled, 'true');
    const before = ctx.cmds.length;
    ctx.els.boostToggle.click();
    await sleep(400);
    eq('S4 关闭态点增强不下发命令', ctx.cmds.length, before);
    ctx.els.boostToggle.click();
    await sleep(400);
    ctx.els.toggle.click();
    await sleep(900);
    eq('S4 重新开启下发 on', ctx.cmds.some(c => /ygb on$/.test(c.trim())), 'true');
    eq('S4 开启后生效数恢复', ctx.els.stRules.textContent, '9432');
  }

  // 场景 5：脏数据
  {
    const ctx = makeEnv((cmds) => ({
      exec(cmd, cb) { cmds.push(cmd); const out = /echo YGB_READY/.test(cmd) ? 'YGB_READY\n' : (/for d in/.test(cmd) ? 'YGB_DIR=/data/adb/modules/yaoguangxiao_boss\n' : 'NOT_JSON'); setTimeout(() => { if (cb) cb(0, out, ''); }, 10); }
    }));
    await sleep(1500);
    const all = ctx.els.errorBar.children.map(c => c.textContent || '').join('\n');
    eq('S5 脏数据 报状态读取失败', all.indexOf('模块状态读取失败') >= 0, 'true');
    eq('S5 脏数据 诊断条可见', ctx.els.errorBar._cls.has('hidden'), 'false');
  }

  // 场景 6：三开关独立，导入/学习按钮不冒充
  {
    const st = { on: 'on', boostOn: 1, base: 251, b0: 9181, rules: 9432, boost: 9181, probe: 1, deep: 1, appReady: 1, queue: 2, lastImport: '2026-11-26 12:00:00' };
    const ctx = makeEnv((cmds) => ({
      exec(cmd, cb) { cmds.push(cmd); const out = fakeYgb(st)(cmd); if (cb) setTimeout(() => cb(0, out, ''), 10); return Promise.resolve(out); }
    }));
    await sleep(1200);
    eq('S6 探针默认开', ctx.els.probeToggle._cls.has('on'), 'true');
    eq('S6 深度默认开', ctx.els.deepToggle._cls.has('on'), 'true');
    eq('S6 学习按钮可用', ctx.els.learnNowBtn.disabled, 'false');
    eq('S6 导入按钮可用', ctx.els.importLearnBtn.disabled, 'false');
    eq('S6 状态含队列/引擎', ctx.els.learnHint.textContent.indexOf('队列 2') >= 0 && ctx.els.learnHint.textContent.indexOf('就绪') >= 0, 'true');

    ctx.els.probeToggle.click();
    await sleep(900);
    eq('S6 探针下发 off', ctx.cmds.some(c => /learn-probe-off$/.test(c.trim())), 'true');
    eq('S6 探针不冒充深度', ctx.cmds.some(c => /learn-deep-off$/.test(c.trim())), 'false');

    ctx.els.deepToggle.click();
    await sleep(900);
    eq('S6 深度下发 off', ctx.cmds.some(c => /learn-deep-off$/.test(c.trim())), 'true');

    ctx.els.importLearnBtn.click();
    await sleep(900);
    eq('S6 导入下发 import-learn', ctx.cmds.some(c => /import-learn$/.test(c.trim())), 'true');
  }

  // 场景 7：请求待处理时不能重复点「学习当前 App」
  {
    const st = { on: 'on', boostOn: 1, base: 251, b0: 9181, rules: 9432, boost: 9181, appReady: 1, reqPending: 1 };
    const ctx = makeEnv((cmds) => ({
      exec(cmd, cb) { cmds.push(cmd); const out = fakeYgb(st)(cmd); if (cb) setTimeout(() => cb(0, out, ''), 10); return Promise.resolve(out); }
    }));
    await sleep(1200);
    eq('S7 请求待处理时学习按钮禁用', ctx.els.learnNowBtn.disabled, 'true');
    eq('S7 请求待处理提示', ctx.els.learnHint.textContent.indexOf('请求待 App 处理') >= 0, 'true');
  }

  // 场景 8：一键同步并应用
  {
    const st = { on: 'on', boostOn: 1, base: 251, b0: 9181, rules: 9432, boost: 9181, appReady: 1 };
    const ctx = makeEnv((cmds) => ({
      exec(cmd, cb) { cmds.push(cmd); const out = fakeYgb(st)(cmd); if (cb) setTimeout(() => cb(0, out, ''), 10); return Promise.resolve(out); }
    }));
    await sleep(1200);
    ctx.els.syncLearnBtn.click();
    await sleep(900);
    eq('S8 同步下发 sync-learn', ctx.cmds.some(c => /sync-learn$/.test(c.trim())), 'true');
  }

  // 场景 9：姚广孝学习总开关关闭
  {
    const st = { on: 'on', boostOn: 1, base: 251, b0: 9181, rules: 9432, boost: 9181, appReady: 1, learnEnabled: false, diag: true };
    const ctx = makeEnv((cmds) => ({
      exec(cmd, cb) { cmds.push(cmd); const out = fakeYgb(st)(cmd); if (cb) setTimeout(() => cb(0, out, ''), 10); return Promise.resolve(out); }
    }));
    await sleep(1200);
    eq('S9 总开关显示关', ctx.els.learnMasterToggle._cls.has('on'), 'false');
    eq('S9 探针禁用', ctx.els.probeToggle.disabled, 'true');
    eq('S9 深度禁用', ctx.els.deepToggle.disabled, 'true');
    eq('S9 学习按钮禁用', ctx.els.learnNowBtn.disabled, 'true');
    eq('S9 导入按钮禁用', ctx.els.importLearnBtn.disabled, 'true');
    eq('S9 同步按钮禁用', ctx.els.syncLearnBtn.disabled, 'true');
    eq('S9 提示含总开关关', ctx.els.learnHint.textContent.indexOf('总开关 关') >= 0, 'true');
    ctx.els.learnMasterToggle.click();
    await sleep(900);
    eq('S9 下发 learn-master-on', ctx.cmds.some(c => /learn-master-on$/.test(c.trim())), 'true');
  }

  // 场景 10：姚广孝诊断开关
  {
    const st = { on: 'on', boostOn: 1, base: 251, b0: 9181, rules: 9432, boost: 9181, appReady: 1, learnEnabled: true, diag: false };
    const ctx = makeEnv((cmds) => ({
      exec(cmd, cb) { cmds.push(cmd); const out = fakeYgb(st)(cmd); if (cb) setTimeout(() => cb(0, out, ''), 10); return Promise.resolve(out); }
    }));
    await sleep(1200);
    eq('S10 诊断显示关', ctx.els.diagToggle._cls.has('on'), 'false');
    eq('S10 提示含诊断关', ctx.els.learnHint.textContent.indexOf('诊断 关') >= 0, 'true');
    ctx.els.diagToggle.click();
    await sleep(900);
    eq('S10 下发 diag-on', ctx.cmds.some(c => /diag-on$/.test(c.trim())), 'true');
  }

  console.log('\n==== WebUI 结果: PASS=' + pass + ' FAIL=' + fail + ' ====');
  process.exit(fail ? 1 : 0);
})();
