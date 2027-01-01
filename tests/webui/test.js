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
    setAttribute(n, v) { el.attrs[n] = v; },
    remove() { el.removed = true; },
    click() { (el.listeners.click || []).forEach(f => f({})); }
  };
  Object.defineProperty(el, 'innerHTML', {
    get() { return _html; },
    set(v) { _html = v; if (v === '') el.children.length = 0; }
  });
  return el;
}

function makeEnv(ksuFactory, shell, opts) {
  const els = {};
  const body = makeEl('body');
  const actions = ['reload', 'status', 'logs', 'restore'].map(a => { const e = makeEl('act-' + a); e.attrs['data-act'] = a; return e; });
  const doc = {
    readyState: 'complete',
    body,
    getElementById(id) { if (!els[id]) els[id] = makeEl(id); return els[id]; },
    createElement() { return makeEl('new'); },
    querySelectorAll(sel) { return sel === '[data-act]' ? actions : []; },
    execCommand(cmd) { doc.copied = cmd === 'copy'; return true; },
    addEventListener() {}
  };
  const cmds = [];
  const hist = [];
  // 还原 index.html 的初始态：诊断条默认隐藏
  els.errorBar = makeEl('errorBar');
  els.errorBar._cls.add('hidden');
  const holder = {};
  const ksuObj = ksuFactory(cmds, hist, holder);
  const clipboard = [];
  const nav = (opts && opts.noClipboard) ? {} : { clipboard: { writeText(t) { clipboard.push(String(t)); return Promise.resolve(); } } };
  const ctx = {
    document: doc, navigator: nav, location: { href: 'ksu://webui' },
    setTimeout, clearTimeout, setInterval, clearInterval, Promise, console, JSON, String, Object, Array,
    Date: (opts && opts.Date) || Date,
    requestAnimationFrame: cb => setTimeout(cb, 0), els, cmds, shell, clipboard
  };
  ctx.window = ctx;
  ctx.window.document = doc;
  ctx.window.ksu = ksuObj;
  ctx.ksu = ksuObj;
  holder.ctx = ctx;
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
  const core = (cmd) => {
    if (/echo YGB_READY/.test(cmd)) return 'YGB_READY\n';
    if (/for d in/.test(cmd)) return 'YGB_DIR=/data/adb/modules/yaoguangxiao_boss\n';
    if (/module\.prop/.test(cmd)) return 'version=v1.9.3\n';
    const status = () => ({
      schema: 2, link: 2, state: state.on, mounted: state.on === 'on' ? 'yes' : 'no',
      rules: state.on === 'on' ? state.rules : 0, base: state.base,
      boost: state.on === 'on' ? state.boost : 0, boostOn: state.boostOn,
      custom: 0, white: 97, learned: 3, cand: 2, learnAuto: state.learnAuto === undefined ? 1 : state.learnAuto,
      learnEnabled: state.learnEnabled === undefined ? 1 : (state.learnEnabled ? 1 : 0),
      diag: state.diag === undefined ? 1 : (state.diag ? 1 : 0),
      probe: state.probe === undefined ? 1 : state.probe,
      deep: state.deep === undefined ? 1 : state.deep,
      importAuto: 1,
      appReady: state.appReady || 0,
      appRunning: state.appRunning || 0,
      appFresh: state.appFresh === undefined ? 1 : state.appFresh,
      appAge: state.appAge === undefined ? 1 : state.appAge,
      appVersion: state.appVersion || '0.4.2-m17',
      reqPending: state.reqPending || 0,
      queue: state.queue || 0,
      lastImport: state.lastImport || '-',
      lastImportOk: state.lastImportOk === undefined ? 1 : state.lastImportOk,
      lastAttemptAt: 0,
      moduleVersion: 'v1.9.3',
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
    if (/\slogs$/.test(cmd)) return '[2026-12-03 01:30:00] 规则已生成: 21901 条域名\n';
    return 'OK\n';
  };
  const SEP = '; echo __YGB_SEP__; ';
  return (cmd) => {
    if (cmd.indexOf(SEP) >= 0) {
      const parts = cmd.split(SEP);
      const head = core(parts[0]);
      const tail = core(parts.slice(1).join(SEP) || '');
      return head + '\n__YGB_SEP__\n' + tail;
    }
    return core(cmd);
  };
}

(async () => {
  // 场景 1：回调式桥接
  {
    const st = { on: 'on', boostOn: 1, base: 251, b0: 9181, rules: 9432, boost: 9181 };
    const ctx = makeEnv((cmds, hist) => ({
      exec(cmd, cb) { if (typeof cb !== 'function') throw new TypeError('callback is not a function'); cmds.push(cmd); hist.push(cmd); const out = fakeYgb(st)(cmd); setTimeout(() => cb(0, out, ''), 10); },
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

  // 场景 2：Promise 式桥接（ksu.exec 返回 Promise，忽略多余参数）
  {
    const st = { on: 'on', boostOn: 1, base: 251, b0: 9181, rules: 9432, boost: 9181 };
    const ctx = makeEnv((cmds) => ({
      exec(cmd) { cmds.push(cmd); return Promise.resolve(fakeYgb(st)(cmd)); }
    }));
    await sleep(600);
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
      exec(cmd, cb) { if (typeof cb !== 'function') throw new TypeError('callback is not a function'); cmds.push(cmd); const out = fakeYgb(st)(cmd); setTimeout(() => cb(0, out, ''), 10); }
    }));
    await sleep(1200);
    ctx.els.toggle.click();
    await sleep(900);
    eq('S4 总开关下发 off', ctx.cmds.some(c => /ygb off(?=;|$)/.test(c.trim())), 'true');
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
    eq('S4 重新开启下发 on', ctx.cmds.some(c => /ygb on(?=;|$)/.test(c.trim())), 'true');
    eq('S4 开启后生效数恢复', ctx.els.stRules.textContent, '9432');
  }

  // 场景 5：脏数据
  {
    const ctx = makeEnv((cmds) => ({
      exec(cmd, cb) { if (typeof cb !== 'function') throw new TypeError('callback is not a function'); cmds.push(cmd); const out = /echo YGB_READY/.test(cmd) ? 'YGB_READY\n' : (/for d in/.test(cmd) ? 'YGB_DIR=/data/adb/modules/yaoguangxiao_boss\n' : 'NOT_JSON'); setTimeout(() => { cb(0, out, ''); }, 10); }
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
      exec(cmd, cb) { if (typeof cb !== 'function') throw new TypeError('callback is not a function'); cmds.push(cmd); const out = fakeYgb(st)(cmd); setTimeout(() => cb(0, out, ''), 10); }
    }));
    await sleep(1200);
    const INDEX = fs.readFileSync(path.join(path.dirname(APP), 'index.html'), 'utf8');
    const CSS = fs.readFileSync(path.join(path.dirname(APP), 'style.css'), 'utf8');
    eq('S6 学习按钮可用', ctx.els.learnNowBtn.disabled, 'false');
    eq('S6 导入按钮可用', ctx.els.importLearnBtn.disabled, 'false');
    eq('S6 状态含队列/引擎', ctx.els.learnHint.textContent.indexOf('队列 2') >= 0 && ctx.els.learnHint.textContent.indexOf('就绪') >= 0, 'true');
    eq('S6 学习区只保留总开关', /id="(diagToggle|probeToggle|deepToggle|learnToggle)"/.test(INDEX), 'false');
    const switchCount = (INDEX.match(/class="switch(?: sm)?"/g) || []).length;
    const roleCount = (INDEX.match(/role="switch"/g) || []).length;
    const ariaCount = (INDEX.match(/aria-checked="false"/g) || []).length;
    eq('S6 所有开关有 switch 语义', switchCount === roleCount && switchCount === ariaCount, 'true');
    eq('S6 CSS 有开/关文案', /content: "关"/.test(CSS) && /content: "开"/.test(CSS), 'true');

    ctx.els.importLearnBtn.click();
    await sleep(900);
    eq('S6 导入下发 import-learn', ctx.cmds.some(c => /import-learn$/.test(c.trim())), 'true');
  }

  // 场景 7：请求待处理时不能重复点「学习当前 App」
  {
    const st = { on: 'on', boostOn: 1, base: 251, b0: 9181, rules: 9432, boost: 9181, appReady: 1, reqPending: 1 };
    const ctx = makeEnv((cmds) => ({
      exec(cmd, cb) { if (typeof cb !== 'function') throw new TypeError('callback is not a function'); cmds.push(cmd); const out = fakeYgb(st)(cmd); setTimeout(() => cb(0, out, ''), 10); }
    }));
    await sleep(1200);
    eq('S7 请求待处理时学习按钮禁用', ctx.els.learnNowBtn.disabled, 'true');
    eq('S7 请求待处理提示', ctx.els.learnHint.textContent.indexOf('请求待 App 处理') >= 0, 'true');
  }

  // 场景 8：一键同步并应用
  {
    const st = { on: 'on', boostOn: 1, base: 251, b0: 9181, rules: 9432, boost: 9181, appReady: 1 };
    const ctx = makeEnv((cmds) => ({
      exec(cmd, cb) { if (typeof cb !== 'function') throw new TypeError('callback is not a function'); cmds.push(cmd); const out = fakeYgb(st)(cmd); setTimeout(() => cb(0, out, ''), 10); }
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
      exec(cmd, cb) { if (typeof cb !== 'function') throw new TypeError('callback is not a function'); cmds.push(cmd); const out = fakeYgb(st)(cmd); setTimeout(() => cb(0, out, ''), 10); }
    }));
    await sleep(1200);
    eq('S9 总开关显示关', ctx.els.learnMasterToggle._cls.has('on'), 'false');
    eq('S9 总开关 aria 为关', ctx.els.learnMasterToggle.getAttribute('aria-checked'), 'false');
    eq('S9 学习按钮禁用', ctx.els.learnNowBtn.disabled, 'true');
    eq('S9 导入按钮禁用', ctx.els.importLearnBtn.disabled, 'true');
    eq('S9 同步按钮禁用', ctx.els.syncLearnBtn.disabled, 'true');
    eq('S9 提示含总开关关', ctx.els.learnHint.textContent.indexOf('总开关 关') >= 0, 'true');
    ctx.els.learnMasterToggle.click();
    await sleep(900);
    eq('S9 下发 learn-master-on', ctx.cmds.some(c => /learn-master-on(?=;|$)/.test(c.trim())), 'true');
  }

  // 场景 10：总开关点击后立即更新语义与外观
  {
    const st = { on: 'on', boostOn: 1, base: 251, b0: 9181, rules: 9432, boost: 9181, appReady: 1, learnEnabled: true };
    const ctx = makeEnv((cmds) => ({
      exec(cmd, cb) { if (typeof cb !== 'function') throw new TypeError('callback is not a function'); cmds.push(cmd); const out = fakeYgb(st)(cmd); setTimeout(() => cb(0, out, ''), 10); }
    }));
    await sleep(1200);
    eq('S10 总开关显示开', ctx.els.learnMasterToggle._cls.has('on'), 'true');
    eq('S10 总开关 aria 为开', ctx.els.learnMasterToggle.getAttribute('aria-checked'), 'true');
    ctx.els.learnMasterToggle.click();
    await sleep(120);
    eq('S10 点击后立即显示关', ctx.els.learnMasterToggle._cls.has('on'), 'false');
    eq('S10 点击后立即更新 aria', ctx.els.learnMasterToggle.getAttribute('aria-checked'), 'false');
    await sleep(900);
    eq('S10 下发 learn-master-off', ctx.cmds.some(c => /learn-master-off(?=;|$)/.test(c.trim())), 'true');
  }

  // 场景 11：主题跟随系统
  {
    const INDEX = fs.readFileSync(path.join(path.dirname(APP), 'index.html'), 'utf8');
    const CSS = fs.readFileSync(path.join(path.dirname(APP), 'style.css'), 'utf8');
    eq('S11 页面声明双主题', /name="color-scheme"/.test(INDEX), 'true');
    eq('S11 脚本监听系统主题', /prefers-color-scheme/.test(INDEX) && /addEventListener\('change'/.test(INDEX), 'true');
    eq('S11 CSS 含浅色变量', /:root\[data-theme="light"\]/.test(CSS), 'true');
  }

  // 场景 12：复制日志到剪贴板
  {
    const st = { on: 'on', boostOn: 1, base: 251, b0: 9181, rules: 9432, boost: 9181 };
    const ctx = makeEnv((cmds) => ({
      exec(cmd, cb) { if (typeof cb !== 'function') throw new TypeError('callback is not a function'); cmds.push(cmd); const out = fakeYgb(st)(cmd); setTimeout(() => cb(0, out, ''), 10); }
    }));
    await sleep(1400);
    const logBtn = ctx.document.querySelectorAll('[data-act]').filter(b => b.attrs['data-act'] === 'logs')[0];
    logBtn.click();
    await sleep(250);
    eq('S12 复制日志写入剪贴板', ctx.clipboard.some(t => t.indexOf('规则已生成') >= 0), 'true');
    eq('S12 日志卡展开', ctx.els.logCard && ctx.els.logCard._cls.has('hidden'), 'false');
  }

  // 场景 13：Clipboard API 不可用时回退 execCommand
  {
    const st = { on: 'on', boostOn: 1, base: 251, b0: 9181, rules: 9432, boost: 9181 };
    const ctx = makeEnv((cmds) => ({
      exec(cmd, cb) { if (typeof cb !== 'function') throw new TypeError('callback is not a function'); cmds.push(cmd); const out = fakeYgb(st)(cmd); setTimeout(() => cb(0, out, ''), 10); }
    }), undefined, { noClipboard: true });
    await sleep(1400);
    const logBtn = ctx.document.querySelectorAll('[data-act]').filter(b => b.attrs['data-act'] === 'logs')[0];
    logBtn.click();
    await sleep(150);
    eq('S13 回退 execCommand 复制', ctx.document.copied, 'true');
  }


  // 场景 14：桥接慢时连点不丢——点击即时翻转、命令串行收敛、最终态跟手
  {
    const st = { on: 'on', boostOn: 1, base: 251, b0: 9181, rules: 9432, boost: 9181 };
    const ctx = makeEnv((cmds) => ({
      exec(cmd, cb) { if (typeof cb !== 'function') throw new TypeError('callback is not a function'); cmds.push(cmd); const out = fakeYgb(st)(cmd); setTimeout(() => cb(0, out, ''), 400); }
    }));
    await sleep(1800);
    eq('S14 启动后总开关为开', ctx.els.toggle._cls.has('on'), 'true');
    ctx.els.toggle.click();
    await sleep(120);
    eq('S14 点击后立即变关', ctx.els.toggle._cls.has('on'), 'false');
    eq('S14 命令在途显示 pending', ctx.els.toggle._cls.has('pending'), 'true');
    ctx.els.toggle.click();
    await sleep(120);
    eq('S14 第二次点击仍即时翻转', ctx.els.toggle._cls.has('on'), 'true');
    await sleep(1500);
    eq('S14 最终状态跟最后一次点击', ctx.els.toggle._cls.has('on'), 'true');
    eq('S14 收敛后清除 pending', ctx.els.toggle._cls.has('pending'), 'false');
    const sent = ctx.cmds.filter(c => /ygb (on|off)(?=;|$)/.test(c.trim())).length;
    eq('S14 两次意图都下发', sent, '2');
  }

  // 场景 15：内容没变时刷新不重建列表 DOM（不打乱滚动、不闪）
  {
    const st = { on: 'on', boostOn: 1, base: 251, b0: 9181, rules: 9432, boost: 9181 };
    const ctx = makeEnv((cmds) => ({
      exec(cmd, cb) { if (typeof cb !== 'function') throw new TypeError('callback is not a function'); cmds.push(cmd); const out = fakeYgb(st)(cmd); setTimeout(() => cb(0, out, ''), 10); }
    }));
    await sleep(1200);
    const firstLearn = ctx.els.learnList.children[0];
    const statusBtn = ctx.document.querySelectorAll('[data-act]').filter(b => b.attrs['data-act'] === 'status')[0];
    statusBtn.click();
    await sleep(700);
    eq('S15 刷新后候选节点复用', ctx.els.learnList.children[0] === firstLearn, 'true');
    eq('S15 刷新不追加重复节点', ctx.els.learnList.children.length, '1');
  }

  // 场景 16：状态没变时刷新对 DOM 零写入（不 textContent / className 标脏）
  {
    const st = { on: 'on', boostOn: 1, base: 251, b0: 9181, rules: 9432, boost: 9181 };
    const ctx = makeEnv((cmds) => ({
      exec(cmd, cb) { if (typeof cb !== 'function') throw new TypeError('callback is not a function'); cmds.push(cmd); const out = fakeYgb(st)(cmd); setTimeout(() => cb(0, out, ''), 10); }
    }));
    await sleep(1200);
    let writes = 0;
    ['stRules', 'learnHint', 'mountHint', 'statePill', 'stBase', 'boostHint'].forEach(id => {
      const el = ctx.els[id];
      let tv = el.textContent, cv = el.className;
      Object.defineProperty(el, 'textContent', { get() { return tv; }, set(v) { writes++; tv = v; }, configurable: true });
      Object.defineProperty(el, 'className', { get() { return cv; }, set(v) { writes++; cv = v; }, configurable: true });
    });
    const statusBtn = ctx.document.querySelectorAll('[data-act]').filter(b => b.attrs['data-act'] === 'status')[0];
    statusBtn.click();
    await sleep(700);
    eq('S16 状态未变刷新不写 DOM', writes, '0');
    st.rules = 9999;
    statusBtn.click();
    await sleep(700);
    eq('S16 状态变化才写入新值', writes > 0 && ctx.els.stRules.textContent, '9999');
  }

  // 场景 17：启动探测合并为一次 exec（桥接回显 + 模块目录 + 版本号）
  {
    const st = { on: 'on', boostOn: 1, base: 251, b0: 9181, rules: 9432, boost: 9181 };
    const ctx = makeEnv((cmds) => ({
      exec(cmd, cb) { if (typeof cb !== 'function') throw new TypeError('callback is not a function'); cmds.push(cmd); const out = fakeYgb(st)(cmd); setTimeout(() => cb(0, out, ''), 10); }
    }));
    await sleep(1300);
    eq('S17 桥接探测只发一次', ctx.cmds.filter(c => /YGB_READY/.test(c)).length, '1');
    eq('S17 探测命令带模块版本读取', ctx.cmds.some(c => /YGB_VER=/.test(c) && /module\.prop/.test(c)), 'true');
    eq('S17 不再单独 grep 版本', ctx.cmds.some(c => /^grep "\^version="/.test(c)), 'false');
  }

  // 场景 18：每日温馨提示——一天一条、同一天稳定、相邻两天不同
  {
    const st = { on: 'on', boostOn: 1, base: 251, b0: 9181, rules: 9432, boost: 9181 };
    const fakeDateAt = (y, mo, d, hh) => {
      const fixed = new Date(y, mo, d, hh || 9, 0, 0).getTime();
      return class FakeDate extends Date {
        constructor(...a) { if (a.length === 0) super(fixed); else super(...a); }
        static now() { return fixed; }
      };
    };
    const mk = (y, mo, d, hh) => makeEnv((cmds) => ({
      exec(cmd, cb) { if (typeof cb !== 'function') throw new TypeError('callback is not a function'); cmds.push(cmd); const out = fakeYgb(st)(cmd); setTimeout(() => cb(0, out, ''), 10); }
    }), undefined, { Date: fakeDateAt(y, mo, d, hh) });
    const ctxA = mk(2026, 11, 25, 9);
    await sleep(900);
    const tipA = ctxA.els.dailyTip.textContent;
    eq('S18 温馨提示已展示', !!tipA && tipA !== '……' && tipA.length >= 10, 'true');
    const ctxB = mk(2026, 11, 25, 23);
    await sleep(900);
    eq('S18 同一天文案一致', ctxB.els.dailyTip.textContent, tipA);
    const ctxC = mk(2026, 11, 26, 9);
    await sleep(900);
    eq('S18 第二天换一条', ctxC.els.dailyTip.textContent !== tipA && ctxC.els.dailyTip.textContent !== '……', 'true');
    const ctxD = mk(2027, 0, 1, 0);
    await sleep(900);
    eq('S18 跨年也有文案', ctxD.els.dailyTip.textContent.length >= 10, 'true');
  }

  // 场景 19：学习卡显示深度补扫与自动写入状态（v1.9.8 默认都开）
  {
    const mk = (st) => makeEnv((cmds) => ({
      exec(cmd, cb) { if (typeof cb !== 'function') throw new TypeError('callback is not a function'); cmds.push(cmd); const out = fakeYgb(st)(cmd); setTimeout(() => cb(0, out, ''), 10); }
    }));
    const on = mk({ on: 'on', boostOn: 1, base: 251, b0: 9181, rules: 9432, boost: 9181, deep: 1, learnAuto: 1 });
    await sleep(300);
    eq('S19 默认提示含深度补扫开', on.els.learnHint.textContent.indexOf('深度补扫 开') >= 0, 'true');
    eq('S19 默认提示含自动写入开', on.els.learnHint.textContent.indexOf('自动写入 开') >= 0, 'true');
    const off = mk({ on: 'on', boostOn: 1, base: 251, b0: 9181, rules: 9432, boost: 9181, deep: 0, learnAuto: 0 });
    await sleep(300);
    eq('S19 关闭后提示含深度补扫关', off.els.learnHint.textContent.indexOf('深度补扫 关') >= 0, 'true');
    eq('S19 关闭后提示含自动写入关', off.els.learnHint.textContent.indexOf('自动写入 关') >= 0, 'true');
  }

  // 场景 20：KernelSU 3.x（mui）桥接——ksu.exec(cmd, optsJson, callbackFuncName) 三参命名回调
  // 真机特征：单参同步版只回最后一行；2 参传 JS 函数回调永远不来；只有三参命名回调可用。
  {
    const st = { on: 'on', boostOn: 1, base: 251, b0: 9181, rules: 9432, boost: 9181 };
    let syncCalls = 0, fnCalls = 0, namedCalls = 0;
    const ctx = makeEnv((cmds, hist, holder) => ({
      exec(a, b, c) {
        if (arguments.length === 1) {
          syncCalls++;
          cmds.push(a);
          const lines = String(fakeYgb(st)(a)).replace(/\n+$/, '').split('\n');
          return lines[lines.length - 1] || '';
        }
        if (typeof b === 'function') {
          fnCalls++;
          cmds.push(a);
          return undefined;
        }
        namedCalls++;
        cmds.push(a);
        const out = fakeYgb(st)(a);
        setTimeout(() => {
          // 真机：管理器 evaluateJavascript("(function(){ try { <cbName>(code, stdout, stderr) } ... })()")
          vm.runInContext("(function(){ try { " + c + "(0, " + JSON.stringify(out) + ", ''); } catch(e) { throw e; } })();", holder.ctx);
        }, 15);
        return undefined;
      },
      toast() {}
    }));
    await sleep(300);
    eq('S20 mui 三参桥接 规则数上屏', ctx.els.stRules && ctx.els.stRules.textContent, '9432');
    eq('S20 mui 三参桥接 状态胶囊', ctx.els.statePill && ctx.els.statePill.textContent, '拦截生效中');
    eq('S20 mui 三参桥接 诊断条隐藏', ctx.els.errorBar._cls.has('hidden'), 'true');
    eq('S20 未调用单参同步 exec', syncCalls, '0');
    eq('S20 未走 2 参函数回调', fnCalls, '0');
    eq('S20 启动只探测一次', ctx.cmds.filter(c => /YGB_READY/.test(c)).length, '1');
    eq('S20 探测后紧接一次 bundle', ctx.cmds.filter(c => /__YGB_LIST__/.test(c)).length, '1');
    eq('S20 候选列表完整上屏', ctx.els.learnList && ctx.els.learnList.children.length, '1');
    const leftovers = Object.keys(ctx).filter(k => k.indexOf('__ygb_bridge_') === 0);
    eq('S20 回调全局函数已清理', leftovers.length, '0');
    ctx.els.toggle.click();
    await sleep(300);
    eq('S20 mui 桥接写命令下发 off', ctx.cmds.some(c => /ygb off(?=;|$)/.test(c.trim())), 'true');
    eq('S20 mui 桥接关闭后胶囊', ctx.els.statePill.textContent, '已暂停');
    eq('S20 写命令也走命名回调', namedCalls >= 4, 'true');
    eq('S20 点击后仍未走单参同步', syncCalls, '0');
  }

  // 场景 21：只有同步单参 ksu.exec(cmd)（只回最后一行）的桥——不能被当成完整输出
  {
    const st = { on: 'on', boostOn: 1, base: 251, b0: 9181, rules: 9432, boost: 9181 };
    let syncCalls = 0;
    const ctx = makeEnv((cmds) => ({
      exec(cmd) {
        syncCalls++;
        cmds.push(cmd);
        const lines = String(fakeYgb(st)(cmd)).replace(/\n+$/, '').split('\n');
        return lines[lines.length - 1] || '';
      }
    }));
    await sleep(600);
    eq('S21 同步单行桥接 不冒充连接成功', ctx.els.errorBar._cls.has('hidden'), 'false');
    eq('S21 同步单行桥接 状态胶囊失败', ctx.els.statePill && ctx.els.statePill.textContent, '连接失败');
    eq('S21 未把最后一行当状态上屏', (ctx.els.stRules && ctx.els.stRules.textContent) || '', '');
    const all = ctx.els.errorBar.children.map(x => x.textContent || '').join('\n');
    eq('S21 诊断说明无可用桥接', all.indexOf('所有桥接方式均不可用') >= 0, 'true');
  }

  // 场景 22：开关写命令与状态刷新合并为一次桥接往返（v2.0）
  {
    const st = { on: 'on', boostOn: 1, base: 251, b0: 9181, rules: 9432, boost: 9181 };
    const ctx = makeEnv((cmds, hist, holder) => ({
      exec(a, b, c) {
        if (arguments.length < 3) throw new TypeError('expected mui 3-arg bridge');
        cmds.push(a);
        const out = fakeYgb(st)(a);
        setTimeout(() => {
          vm.runInContext("(function(){ try { " + c + "(0, " + JSON.stringify(out) + ", ''); } catch(e) { throw e; } })();", holder.ctx);
        }, 10);
        return undefined;
      },
      toast() {}
    }));
    await sleep(400);
    const before = ctx.cmds.length;
    ctx.els.toggle.click();
    await sleep(500);
    eq('S22 开关只发一次桥接往返', ctx.cmds.length - before, '1');
    const cmd = ctx.cmds[ctx.cmds.length - 1] || '';
    eq('S22 单条命令内含写操作', /ygb off; echo __YGB_SEP__; .*ui-status/.test(cmd), 'true');
    eq('S22 同一次回显刷新状态', ctx.els.stRules.textContent, '0');
    eq('S22 胶囊已暂停', ctx.els.statePill.textContent, '已暂停');
  }

  // 场景 23：桥接丢了分隔符/状态段时，退回单独 ui-status 刷新（不能卡在旧状态）
  {
    const st = { on: 'on', boostOn: 1, base: 251, b0: 9181, rules: 9432, boost: 9181 };
    const ctx = makeEnv((cmds) => ({
      exec(cmd, cb) {
        if (typeof cb !== 'function') throw new TypeError('callback is not a function');
        cmds.push(cmd);
        let out;
        if (cmd.indexOf('__YGB_SEP__') >= 0) {
          // 模拟某些管理器只回传命令第一段
          out = String(fakeYgb(st)(cmd.split('; echo __YGB_SEP__; ')[0])).split('\n')[0] + '\n';
        } else {
          out = fakeYgb(st)(cmd);
        }
        setTimeout(() => cb(0, out, ''), 10);
      }
    }));
    await sleep(400);
    const before = ctx.cmds.length;
    ctx.els.toggle.click();
    await sleep(500);
    eq('S23 丢分隔符后回退单独刷新', ctx.cmds.slice(before).filter(c => /ygb ui-status$/.test(c.trim())).length >= 1, 'true');
    eq('S23 回退刷新后生效数归零', ctx.els.stRules.textContent, '0');
    eq('S23 回退刷新后胶囊已暂停', ctx.els.statePill.textContent, '已暂停');
    eq('S23 没有把失败误报出来', ctx.els.errorBar._cls.has('hidden'), 'true');
  }

  console.log('\n==== WebUI 结果: PASS=' + pass + ' FAIL=' + fail + ' ====');
  process.exit(fail ? 1 : 0);
})();
