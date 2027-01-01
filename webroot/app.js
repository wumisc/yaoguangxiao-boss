/* 姚广孝 BOSS · KSU WebUI 控制面板 */
(function () {
  'use strict';

  var MODDIR = '/data/adb/modules/yaoguangxiao_boss';
  var CMD = '/system/bin/sh ' + MODDIR + '/bin/ygb';
  var busy = false;
  var bridgeLabel = '';
  var diagLog = [];

  var $ = function (id) { return document.getElementById(id); };

  // 差值写入：6 秒轮询里状态大多没变，textContent / className / disabled 写相同值也会让浏览器标脏，
  // 这里全部先比对再写，状态不变时 render() 对 DOM 零改动。
  var textCache = {};
  function setText(el, v) {
    if (!el) return;
    var s = String(v);
    if (textCache[el.id] === s) return;
    textCache[el.id] = s;
    el.textContent = s;
  }
  function setClass(el, v) {
    if (el && el.className !== v) el.className = v;
  }
  function setDisabled(el, v) {
    if (el && el.disabled !== !!v) el.disabled = !!v;
  }
  function setTitle(el, v) {
    if (el && el.title !== v) el.title = v;
  }

  function setSwitch(el, on) {
    if (!el) return;
    var v = !!on;
    if (el.classList.contains('on') !== v) el.classList.toggle('on', v);
    var aria = v ? 'true' : 'false';
    if (el.getAttribute('aria-checked') !== aria) el.setAttribute('aria-checked', aria);
  }

  function logDiag(s) {
    diagLog.push(s);
    if (diagLog.length > 20) diagLog.shift();
  }

  function pick(v) {
    if (v == null) return '';
    if (typeof v === 'string') return v;
    if (typeof v === 'object') return String(v.stdout || v.output || '') + String(v.stderr || '');
    return String(v);
  }

  /* ---------------- 单次尝试 ----------------
     只认三种成功信号：
       1) 命名回调 / 函数回调里拿到的完整 stdout+stderr；
       2) Promise resolve 的 { errno, stdout, stderr }（或字符串）；
       3) 同步返回带 stdout/output 字段的对象。
     刻意不接受「同步返回字符串」：KernelSU 3.x（mui）的 ksu.exec(cmd) 单参数同步版
     底层是 libsu fastCmd，只回输出最后一行。把它当完整输出会让 ui-status 只读到
     最后一行、候选列表只剩一条，属于静默错数据，宁可报错也不能用。 */
  function attempt(runner, label, timeoutMs) {
    return new Promise(function (resolve, reject) {
      var settled = false;
      var cleanup = null;
      var timer = setTimeout(function () {
        if (settled) return;
        settled = true;
        if (cleanup) { try { cleanup(); } catch (e) {} cleanup = null; }
        logDiag(label + ' -> 超时');
        reject(new Error('超时'));
      }, timeoutMs);

      function finish() {
        clearTimeout(timer);
        if (cleanup) { try { cleanup(); } catch (e) {} cleanup = null; }
      }
      function ok(v) {
        if (settled) return;
        settled = true; finish(); resolve(pick(v));
      }
      function bad(e) {
        if (settled) return;
        settled = true; finish();
        logDiag(label + ' -> ' + ((e && e.message) || '不可用'));
        reject(e || new Error(label + ' 失败'));
      }

      try {
        var ret = runner(ok, bad);
        if (ret && typeof ret.cleanup === 'function') cleanup = ret.cleanup;
        if (ret && typeof ret.then === 'function') {
          ret.then(function (v) { ok(v); }, bad);
        } else if (ret && typeof ret === 'object' && ('stdout' in ret || 'output' in ret)) {
          ok(ret);
        }
      } catch (e) {
        bad(e);
      }
    });
  }

  /* ---------------- 策略表：不同 KSU 版本桥接 API 不同 ----------------
     新版 KernelSU 3.x（mui，页面跑在 https://mui.kernelsu.org）的原生签名是
       ksu.exec(command, optionsJsonString, callbackFuncName)
     命令在原生层同步执行（执行期间 JS 线程被阻塞），结束后管理器用
     evaluateJavascript 调全局函数 callbackFuncName(errno, stdout, stderr)。
     第 2 个参数是 JSON 字符串 {"cwd","env"}，这里传 '{}'。
     不能把 JS function 当回调传进去——它会被转成源码字符串拼进 eval 导致语法错、
     回调永远不来（旧版“桥接无回显”的根因）。 */
  var cbSeq = 0;

  function strategies(cmd) {
    return [
      {
        label: 'ksu.exec(cmd, opts, cbName)',
        run: function (ok) {
          if (!window.ksu || typeof window.ksu.exec !== 'function') throw new Error('ksu.exec 不可用');
          var name = '__ygb_bridge_' + (++cbSeq) + '_' + (Date.now() % 100000000);
          var cleanup = function () { try { delete window[name]; } catch (e) {} };
          window[name] = function (errno, stdout, stderr) {
            cleanup();
            ok(String(stdout || '') + String(stderr || ''));
          };
          var ret;
          try {
            ret = window.ksu.exec(cmd, '{}', name);
          } catch (e) {
            cleanup();
            throw e;
          }
          // 某些分支忽略多余参数直接走单参同步版：只回最后一行，不能当全量输出
          if (typeof ret === 'string') { cleanup(); throw new Error('只回同步单行，不完整'); }
          if (ret && typeof ret.then === 'function') { cleanup(); return ret; }
          return { cleanup: cleanup };
        }
      },
      {
        /* 老分支 / 第三方管理器：第二个参数直接是 JS 函数 */
        label: 'ksu.exec(cmd, cb)',
        run: function (ok) {
          if (!window.ksu || typeof window.ksu.exec !== 'function') throw new Error('ksu.exec 不可用');
          var ret = window.ksu.exec(cmd, function (errno, stdout, stderr) {
            ok(String(stdout || '') + String(stderr || ''));
          });
          if (typeof ret === 'string') throw new Error('只回同步单行，不完整');
          return ret;
        }
      },
      {
        label: 'ksu.execCommand(cmd, cb)',
        run: function (ok) {
          if (!window.ksu || typeof window.ksu.execCommand !== 'function') throw new Error('无 execCommand');
          var ret = window.ksu.execCommand(cmd, function (errno, stdout, stderr) {
            ok(String(stdout || '') + String(stderr || ''));
          });
          if (typeof ret === 'string') throw new Error('只回同步单行，不完整');
          return ret;
        }
      },
      {
        label: 'ksu.shell(cmd)',
        run: function () {
          if (!window.ksu || typeof window.ksu.shell !== 'function') throw new Error('无 shell');
          var r = window.ksu.shell(cmd);
          if (typeof r === 'string') throw new Error('只回同步单行，不完整');
          return r;
        }
      },
      {
        label: 'ksu.run(cmd)',
        run: function () {
          if (!window.ksu || typeof window.ksu.run !== 'function') throw new Error('无 run');
          var r = window.ksu.run(cmd);
          if (typeof r === 'string') throw new Error('只回同步单行，不完整');
          return r;
        }
      },
      {
        /* 某些分支的 Promise 版 ksu.exec(cmd)；3.x 的同步单行版在这里会被拒绝 */
        label: 'ksu.exec(cmd) Promise',
        run: function () {
          if (!window.ksu || typeof window.ksu.exec !== 'function') throw new Error('ksu.exec 不可用');
          var r = window.ksu.exec(cmd);
          if (typeof r === 'string') throw new Error('只回同步单行，不完整');
          if (r && typeof r.then === 'function') return r;
          throw new Error('无 Promise 返回');
        }
      }
    ];
  }

  var cachedKind = -1;
  var EXEC_TIMEOUT = 8000;   // 主通道默认超时；耗时命令在调用处单独放宽
  var LEGACY_TIMEOUT = 1200; // 备用通道只给短暂窗口，别让报错等太久

  function exec(command, timeoutMs) {
    var limit = timeoutMs > 0 ? timeoutMs : EXEC_TIMEOUT;
    var list = strategies(command);

    function attemptKind(kind, t) {
      return attempt(list[kind].run, list[kind].label, t).then(function (out) {
        cachedKind = kind;
        bridgeLabel = list[kind].label;
        return out;
      });
    }

    function runChain(from) {
      if (from >= list.length) {
        return Promise.reject(new Error('所有桥接方式均不可用'));
      }
      var t = from === 0 ? limit : Math.min(limit, LEGACY_TIMEOUT);
      return attemptKind(from, t)['catch'](function () {
        return runChain(from + 1);
      });
    }

    // 只缓存“通道种类”，命令必须每次重建，否则所有请求都会跑成第一次的命令
    if (cachedKind >= 0 && list[cachedKind]) {
      var tCached = cachedKind === 0 ? limit : Math.min(limit, LEGACY_TIMEOUT);
      return attemptKind(cachedKind, tCached)['catch'](function () {
        cachedKind = -1;
        bridgeLabel = '';
        return runChain(0);
      });
    }
    return runChain(0);
  }

  /* v2.0：开关命令 + 状态刷新合并成一次桥接往返。
     旧流程：exec("ygb off") 回来后再 exec("ygb ui-status")，两次跨进程/两次回显等待；
     现在一条命令里跑完写操作，用分隔符隔开，再带一段 ui-status，同一次回调里拿回两份结果。
     桥接异常（分隔符或 JSON 缺失）时返回 status=''，调用方自动退回原来的单独刷新。 */
  var STATUS_SEP = '__YGB_SEP__';
  function execWithStatus(command, timeoutMs) {
    return exec(command + '; echo ' + STATUS_SEP + '; ' + CMD + ' ui-status', timeoutMs).then(function (text) {
      var s = String(text || '');
      var i = s.indexOf(STATUS_SEP);
      if (i < 0) return { out: s, status: '' };
      var tail = s.slice(i + STATUS_SEP.length);
      return { out: s.slice(0, i), status: tail.indexOf('"schema"') >= 0 ? tail : '' };
    });
  }

  /* ---------------- 提示 / 错误条 ---------------- */
  var lastToast = { msg: '', at: 0 };
  function toast(msg, isErr) {
    var now = Date.now();
    // 同一条提示在 600ms 内只弹一次：快速连点开关时不会堆一屏 toast。
    if (msg === lastToast.msg && now - lastToast.at < 600) return;
    lastToast = { msg: msg, at: now };
    var el = document.createElement('div');
    el.className = 'toast' + (isErr ? ' err' : '');
    el.textContent = msg;
    document.body.appendChild(el);
    requestAnimationFrame(function () { el.classList.add('show'); });
    setTimeout(function () {
      el.classList.remove('show');
      setTimeout(function () { el.remove(); }, 250);
    }, 1900);
    // 不再同时调 ksu.toast：原生 toast 和页内 toast 会叠成两层，看起来像“点了两次”。
  }

  function showError(title, detail) {
    var bar = $('errorBar');
    if (!bar) return;
    var env = [];
    env.push('window.ksu: ' + (window.ksu ? '存在' : '不存在'));
    if (window.ksu) {
      try {
        env.push('可用方法: ' + Object.keys(window.ksu).join(', '));
      } catch (e) { env.push('方法枚举失败'); }
    }
    env.push('页面: ' + (location.href || ''));
    env.push('尝试链: ' + (diagLog.join(' | ') || '无'));
    if (bridgeLabel) env.push('当前通道: ' + bridgeLabel);

    bar.innerHTML = '';
    var h = document.createElement('div');
    h.className = 'eb-title';
    h.textContent = title;
    bar.appendChild(h);

    var d = document.createElement('pre');
    d.className = 'eb-detail';
    d.textContent = (detail ? detail + '\n\n' : '') + env.join('\n');
    bar.appendChild(d);

    var row = document.createElement('div');
    row.className = 'eb-actions';

    var retry = document.createElement('button');
    retry.className = 'btn primary';
    retry.textContent = '重新连接';
    retry.addEventListener('click', function () {
      cachedKind = -1;
      diagLog = [];
      boot();
    });

    var copy = document.createElement('button');
    copy.className = 'btn';
    copy.textContent = '复制诊断信息';
    copy.addEventListener('click', function () {
      var txt = title + '\n' + d.textContent;
      try {
        if (navigator.clipboard) navigator.clipboard.writeText(txt);
        toast('诊断信息已复制');
      } catch (e) { toast('请手动长按复制', true); }
    });

    row.appendChild(retry);
    row.appendChild(copy);
    bar.appendChild(row);
    bar.classList.remove('hidden');
  }

  function hideError() {
    var bar = $('errorBar');
    if (bar) bar.classList.add('hidden');
  }

  /* ---------------- 渲染 ---------------- */
  var state = {
    on: false, mounted: false, boostOn: true, loaded: false,
    base: 0, boost: 0, learned: 0, cand: 0, learnAuto: true,
    learnEnabled: true, diag: true,
    probe: true, deep: true, importAuto: true, appReady: false, appRunning: false,
    appFresh: false, appAge: 0, appVersion: '',
    queue: 0, lastImport: '-', lastImportOk: true, lastAttemptAt: 0, reqPending: false,
    moduleVersion: '', moduleTotal: 0, moduleNew: 0, moduleAt: 0, moduleMounted: false,
    moduleAutoApply: false, link: 0, refreshing: false, lastRefreshAt: 0, logText: ''
  };

  var tagsCache = {};
  var learnCache = '';

  /* ---------------- 开关控制器：点击即变色 + 串行收敛 ----------------
     旧实现用全局 busy 丢弃点击：桥接一次要几百毫秒到两秒，这期间再点开关完全没反应，
     视觉还可能被定时刷新的旧状态顶回去。现在每个开关各存一份「用户意图 want /
     设备确认 have」：点击立刻翻转视觉，命令串行下发，连点只发最终态；
     状态刷新只在没有待确认意图时才回写，所以开关不会回弹。 */
  var switches = {};

  function createSwitch(cfg) {
    var sending = false;
    var want = null;
    var have = null;

    function el() { return $(cfg.id); }

    function setPending(on) {
      var e = el();
      if (e && e.classList) e.classList.toggle('pending', !!on);
    }

    function set(v) {
      cfg.write(v);
      render();
    }

    function pump() {
      if (sending) return;
      if (want === null) { setPending(false); return; }
      if (have !== null && want === have) { want = null; setPending(false); return; }
      var target = want;
      sending = true;
      setPending(true);
      cfg.send(target).then(function (res) {
        sending = false;
        var out = (res && typeof res === 'object' && 'out' in res) ? res.out : res;
        var statusText = (res && typeof res === 'object' && res.status) || '';
        if (/^OK(?:\s|$)/.test(String(out || '').trim())) {
          have = target;
          var settled = want === target;
          if (settled) { want = null; setPending(false); }
          // 命令成功：已经把最新 ui-status 一并带回来了就直接用，不再多发一次 exec。
          var fresh = false;
          if (statusText) {
            try { fresh = applyStatus(statusText) === true; } catch (e2) { fresh = false; }
          }
          if (cfg.after) cfg.after(settled, fresh);
          if (!settled) pump();
        } else {
          var back = have === null ? !target : have;
          want = null;
          set(back);
          setPending(false);
          toast(String(out || '').trim() || '操作失败', true);
        }
      }, function (e) {
        sending = false;
        var back = have === null ? !target : have;
        want = null;
        set(back);
        setPending(false);
        toast(e && e.message ? e.message : '操作失败', true);
      });
    }

    return {
      id: cfg.id,
      tap: function () {
        if (cfg.blocked && cfg.blocked()) {
          toast(cfg.blockedMsg || '当前不可操作', true);
          return;
        }
        var next = !cfg.read();
        set(next);
        want = next;
        setPending(true);
        pump();
      },
      /** 状态刷新用：只在没有待确认意图时采纳设备值，不触发 render（由 applyStatus 统一收尾）。 */
      sync: function (v) {
        if (sending || want !== null) return;
        have = v;
        cfg.write(v);
      },
      busy: function () { return sending || (want !== null && want !== have); },
      sending: function () { return sending; }
    };
  }

  function initSwitches() {
    switches.master = createSwitch({
      id: 'toggle',
      read: function () { return state.on; },
      write: function (v) { state.on = v; if (!v) state.mounted = false; },
      send: function (on) { return execWithStatus(CMD + (on ? ' on' : ' off'), 20000); },
      after: function (settled, fresh) {
        if (settled) toast(state.on ? '拦截已开启' : '拦截已暂停');
        if (!fresh) refreshStatus(true);
      }
    });
    switches.boost = createSwitch({
      id: 'boostToggle',
      read: function () { return state.boostOn; },
      write: function (v) { state.boostOn = v; },
      send: function (on) { return execWithStatus(CMD + (on ? ' boost-on' : ' boost-off'), 20000); },
      blocked: function () { return !state.on || switches.master.busy(); },
      blockedMsg: '总开关正在切换，稍等一下',
      after: function (settled, fresh) {
        if (settled) toast(state.boostOn ? '强力模式已开启' : '强力模式已关闭');
        if (!fresh) refreshStatus(true);
      }
    });
    switches.learn = createSwitch({
      id: 'learnMasterToggle',
      read: function () { return state.learnEnabled; },
      write: function (v) { state.learnEnabled = v; },
      send: function (on) { return execWithStatus(CMD + (on ? ' learn-master-on' : ' learn-master-off')); },
      after: function (settled, fresh) {
        if (settled) toast(state.learnEnabled ? '姚广孝学习总开关已开' : '姚广孝学习总开关已关');
        if (!fresh) refreshStatus(true);
      }
    });
  }

  function render() {
    var sw = $('toggle');
    setSwitch(sw, state.on);

    var pill = $('statePill');
    if (pill) {
      setText(pill, state.on ? (state.mounted ? '拦截生效中' : '已开启·待挂载') : '已暂停');
      setClass(pill, 'pill ' + (state.on ? 'pill-on' : 'pill-off'));
    }

    setText($('mountHint'), state.on
      ? (state.mounted ? 'hosts 已挂载，广告请求正在被拦截' : '规则已开启，但 hosts 尚未挂载，可点「立即重载规则」')
      : '总开关已关闭：全部规则停用，系统 hosts 已还原（重启后仍保持关闭）');

    var bt = $('boostToggle');
    setSwitch(bt, state.boostOn);

    setText($('boostHint'), state.boostOn
      ? '已开启：精选 ' + state.base + ' + 增强 ' + state.boost + ' 条'
      : '已关闭：仅保留精选 ' + state.base + ' 条，兼容性优先');

    // 总开关关闭时，增强开关置灰（规则不参与任何拦截）
    setDisabled(bt, !state.on);

    var lm = $('learnMasterToggle');
    setSwitch(lm, state.learnEnabled);

    var lh = $('learnHint');
    if (lh) {
      var heart = state.appFresh
        ? (state.appAge <= 1 ? '刚刚' : state.appAge + 's 前')
        : '无心跳';
      setText(lh,
        '总开关 ' + (state.learnEnabled ? '开' : '关') +
        ' · 已确认 ' + state.learned + ' 条 · 候选 ' + state.cand +
        ' · 队列 ' + state.queue +
        ' · 深度补扫 ' + (state.deep ? '开' : '关') +
        ' · 自动写入 ' + (state.learnAuto ? '开' : '关') +
        ' · App 学习引擎 ' + (state.appReady ? '就绪' : (state.appRunning ? '等待心跳' : '未接入')) +
        ' · 心跳 ' + heart +
        (state.reqPending ? ' · 请求待 App 处理' : '') +
        (state.lastImport && state.lastImport !== '-' ? ' · 上次导入 ' + state.lastImport : '') +
        (!state.lastImportOk ? ' · 上次同步失败' : '') +
        (state.moduleVersion
          ? ' · 模块 ' + state.moduleVersion + ' 已导入 ' + state.moduleTotal + ' 条' +
            (state.moduleNew ? '（本次新增 ' + state.moduleNew + '）' : '') +
            ' · 自动应用 ' + (state.moduleAutoApply ? '开' : '关')
          : ' · 模块未回写'));
    }

    var now = $('learnNowBtn');
    if (now) {
      setDisabled(now, !state.appReady || state.reqPending || !state.learnEnabled);
      setTitle(now, !state.learnEnabled
        ? '姚广孝学习总开关已关'
        : (state.reqPending
          ? '等待 App 处理上一次学习请求'
          : (state.appReady ? '让 App 学习当前界面' : '等待 App 心跳（确认 App 正在运行）')));
    }
    var imp = $('importLearnBtn');
    if (imp) {
      setDisabled(imp, !state.learnEnabled);
      setTitle(imp, state.learnEnabled
        ? '只读取 App 学习结果并并入 learned.txt，不强制重载 hosts'
        : '姚广孝学习总开关已关');
    }
    var sync = $('syncLearnBtn');
    if (sync) {
      setDisabled(sync, !state.learnEnabled);
      setTitle(sync, state.learnEnabled
        ? '导入 App 学习结果，并立即重建、挂载 hosts'
        : '姚广孝学习总开关已关');
    }
  }

  function applyStatus(raw) {
    var lines = String(raw || '').trim().split('\n');
    var data = null;
    for (var i = lines.length - 1; i >= 0; i--) {
      var line = lines[i].trim();
      if (!line || line.charAt(0) !== '{' || line.indexOf('"schema"') < 0) continue;
      try { data = JSON.parse(line); } catch (e) { data = null; }
      if (data && data.schema) break;
    }
    if (!data || !data.schema) {
      showError('模块状态读取失败', '原始输出：' + (String(raw || '').slice(0, 300) || '（空）'));
      return false;
    }
    state.link = data.link || 0;
    var parsedOn = data.state === 'on';
    var parsedBoost = data.boostOn !== 0;
    var parsedLearn = data.learnEnabled !== 0 && data.learnEnabled !== false;
    // 开关状态由控制器裁决：有待确认的点击时，不让定时刷新把视觉顶回旧值。
    if (switches.master) switches.master.sync(parsedOn); else state.on = parsedOn;
    if (!switches.master || !switches.master.busy()) state.mounted = data.mounted === 'yes';
    if (switches.boost) switches.boost.sync(parsedBoost); else state.boostOn = parsedBoost;
    if (switches.learn) switches.learn.sync(parsedLearn); else state.learnEnabled = parsedLearn;
    state.base = data.base || 0;
    state.boost = data.boost || 0;
    state.learned = data.learned || 0;
    state.cand = data.cand || 0;
    state.learnAuto = data.learnAuto === 1;
    state.diag = data.diag !== 0 && data.diag !== false;
    state.probe = data.probe !== 0;
    state.deep = data.deep !== 0;
    state.importAuto = data.importAuto !== 0;
    state.appReady = data.appReady === 1;
    state.appRunning = data.appRunning === 1;
    state.appFresh = data.appFresh === 1;
    state.appAge = data.appAge || 0;
    state.appVersion = data.appVersion || '';
    state.reqPending = data.reqPending === 1;
    state.queue = data.queue || 0;
    state.lastImport = data.lastImport || '-';
    state.lastImportOk = data.lastImportOk !== 0;
    state.lastAttemptAt = data.lastAttemptAt || 0;
    state.moduleVersion = data.moduleVersion || '';
    state.moduleTotal = data.moduleTotal || 0;
    state.moduleNew = data.moduleNew || 0;
    state.moduleAt = data.moduleAt || 0;
    state.moduleMounted = data.moduleMounted === true;
    state.moduleAutoApply = data.moduleAutoApply === true;
    state.loaded = true;
    state.lastRefreshAt = Date.now();
    setText($('stRules'), data.rules || 0);
    setText($('stBase'), data.base || 0);
    setText($('stBoost'), data.boost || 0);
    setText($('stCustom'), data.custom || 0);
    setText($('whiteCount'), ' · 已放行 ' + (data.white || 0) + ' 条');
    render();
    return true;
  }

  function renderTags(boxId, text, delKind) {
    var box = $(boxId);
    if (!box) return;
    // 内容没变就不重建 DOM：避免定时刷新把列表滚动位置打断、整片闪一下。
    var cacheKey = delKind + '\u0000' + String(text || '');
    if (tagsCache[boxId] === cacheKey) return;
    tagsCache[boxId] = cacheKey;
    var lines = String(text || '').split('\n').filter(function (l) {
      var s = l.trim();
      return s && s.charAt(0) !== '#';
    });
    box.innerHTML = '';
    if (!lines.length) {
      box.innerHTML = '<p class="empty">' + (delKind === 'del' ? '暂无自定义规则' : '暂无白名单') + '</p>';
      return;
    }
    lines.forEach(function (l) {
      var row = document.createElement('div');
      row.className = 'tag';
      var t = document.createElement('span');
      t.textContent = l.trim();
      var b = document.createElement('button');
      b.className = 'del';
      b.type = 'button';
      b.textContent = '×';
      b.addEventListener('click', guard(function () {
        return exec(CMD + ' ' + delKind + ' ' + l.trim(), 20000).then(function () {
          toast('已移除 ' + l.trim());
          return refreshAll();
        });
      }));
      row.appendChild(t);
      row.appendChild(b);
      box.appendChild(row);
    });
  }

  /** 学习候选：域名 / 被几个 App 用到 / 加入 or 忽略 */
  function renderLearn(text) {
    var box = $('learnList');
    if (!box) return;
    var raw = String(text || '');
    if (learnCache === raw) return;
    learnCache = raw;
    var lines = raw.split('\n').filter(function (l) { return l.trim() && l.trim().charAt(0) !== '#'; });
    box.innerHTML = '';
    if (!lines.length) {
      box.innerHTML = '<p class="empty">暂无候选。多开几个 App 就会攒出来。</p>';
      return;
    }
    lines.forEach(function (l) {
      var f = l.split('\t');
      var d = (f[0] || '').trim();
      if (!d) return;
      var row = document.createElement('div');
      row.className = 'tag';
      var t = document.createElement('span');
      t.textContent = d + (f[1] ? ' · ' + f[1] + ' 个 App' : '');
      row.appendChild(t);

      var add = document.createElement('button');
      add.className = 'del';
      add.type = 'button';
      add.textContent = '＋';
      add.title = '加入自定义规则';
      add.addEventListener('click', guard(function () {
        return exec(CMD + ' add ' + d, 20000).then(function () { toast('已加入 ' + d); return refreshAll(); });
      }));
      row.appendChild(add);

      var ign = document.createElement('button');
      ign.className = 'del';
      ign.type = 'button';
      ign.textContent = '×';
      ign.title = '忽略';
      ign.addEventListener('click', guard(function () {
        return exec(CMD + ' learn-ignore ' + d).then(function () { toast('已忽略 ' + d); return refreshAll(); });
      }));
      row.appendChild(ign);

      box.appendChild(row);
    });
  }

  function refreshAll(silent) {
    if (state.refreshing) return Promise.resolve(false);
    state.refreshing = true;
    // 优先一次桥接往返拿齐状态、自定义、白名单、候选；部分 KSU 版本的 exec
    // 只回传复合命令的最后一段，拿不到分隔标记时自动退回逐条读取。
    var bundle = CMD + ' ui-status; echo __YGB_LIST__; ' + CMD + ' list; echo __YGB_WHITE__; ' + CMD + ' white; echo __YGB_CAND__; ' + CMD + ' learn-cand';
    return exec(bundle, 12000).then(function (out) {
      var text = String(out || '');
      if (text.indexOf('__YGB_LIST__') < 0 || text.indexOf('__YGB_WHITE__') < 0 || text.indexOf('__YGB_CAND__') < 0) {
        logDiag('复合命令缺少分隔标记，改为逐条读取');
        return refreshPieces();
      }
      var a = text.split('__YGB_LIST__');
      var b = (a[1] || '').split('__YGB_WHITE__');
      var c = (b[1] || '').split('__YGB_CAND__');
      if (!applyStatus(a[0])) throw new Error('状态解析失败');
      renderTags('customList', b[0], 'del');
      renderTags('whiteList', c[0], 'white-del');
      renderLearn(c[1] || '');
      hideError();
      return true;
    }).then(function (v) {
      state.refreshing = false;
      return v;
    }, function (e) {
      state.refreshing = false;
      if (!silent) toast(e && e.message ? e.message : '刷新失败', true);
      throw e;
    });
  }

  function refreshPieces() {
    return exec(CMD + ' ui-status').then(function (out) {
      if (!applyStatus(out)) throw new Error('状态解析失败');
      return exec(CMD + ' list');
    }).then(function (out) {
      renderTags('customList', out, 'del');
      return exec(CMD + ' white');
    }).then(function (out) {
      renderTags('whiteList', out, 'white-del');
      return exec(CMD + ' learn-cand');
    }).then(function (out) {
      renderLearn(out);
      hideError();
      return true;
    });
  }

  /** 自动刷新只读一条 ui-status（一次 shell），不再每轮都跑 list/white/learn-cand 四条。 */
  function refreshStatus(silent) {
    if (state.refreshing) return Promise.resolve(false);
    state.refreshing = true;
    return exec(CMD + ' ui-status').then(function (out) {
      state.refreshing = false;
      var okk = applyStatus(out);
      if (!okk) throw new Error('状态解析失败');
      return true;
    }, function (e) {
      state.refreshing = false;
      if (!silent) toast(e && e.message ? e.message : '刷新失败', true);
      throw e;
    });
  }

  function guard(fn) {
    return function () {
      if (busy) return;
      busy = true;
      Promise.resolve()
        .then(fn)
        ['catch'](function (e) {
          toast(e && e.message ? e.message : '操作失败', true);
        })
        .then(function () { busy = false; });
    };
  }

  // 每日温馨提示：按本地日期取模，同一天稳定一条、跨天自动换；文案原创，不假托任何人。
  var DAILY_TIPS = [
    '日子呀，要慢慢过。饭一口一口吃，路一步一步走，急不来的。',
    '心里别装太多事，装多了累得慌；放下一点，人就轻快一点。',
    '笑一笑，十年少。今天不管多忙，也记得给自己一个笑脸。',
    '今天天大的事，到了明天，也就是个故事。先把心放宽。',
    '身体是本钱，困了就睡，饿了就吃，别总硬撑着。',
    '遇事先深呼吸，慢慢数三口气，你会发现呀，没那么难。',
    '心里有光，走到哪儿都不算黑。你呀，就是自己的那盏灯。',
    '手里攥得太紧，什么都接不住；该放下的，就轻轻放下。',
    '对人厚道一点，不吃亏的。善良这东西，早晚会绕回来。',
    '今天没做好也没关系，太阳明天照常升起来。歇一歇，再来。',
    '知足常乐，不是不上进，是懂得珍惜眼前这点好。',
    '生气的时候少说一句，过后你会谢谢今天的自己。',
    '喝口热茶，歇一歇。日子不是赶路，是看风景。',
    '做一件事，就像一件事。心静下来，事情自然就顺了。',
    '别老跟自己较劲，你已经做得挺好了，给自己点个赞吧。',
    '钱财身外物，够用就好，心安呀，才是最值钱的。',
    '老朋友要常联系，一句“近来好吗”，能暖人一整天。',
    '烦恼就像天上的云，风一吹就散了。别盯着它看。',
    '日子是自己的，别活给别人看，自己舒坦最要紧。',
    '能帮人一把就帮一把，善良是这世上最好的通行证。',
    '跌倒了就歇会儿再爬起来，谁这辈子还没磕磕绊绊过呢。',
    '心宽一寸，路宽一丈。别为小事，堵了自己的心。',
    '今天也是新的一天，值得好好对待，别将就，也别凑合。',
    '少一点抱怨，多一点行动，好日子呀，都是干出来的。',
    '家和万事兴。回家多陪家人说说话，这比什么都强。',
    '开心是一天，不开心也是一天，那咱们干嘛不选开心呢。',
    '累了就歇歇脚，别亏待自己。把身体照顾好，就是最大的本事。',
    '人这一辈子，一半是烟火，一半是清欢。两样都要尝尝。',
    '慢慢来，别着急。好东西呀，都是慢慢长出来的。',
    '心里存着善念，眼里就有光，脚下就有路。',
    '记住喽：你已经很了不起了，慢慢来，一切都来得及。'
  ];
  var tipDayKey = '';
  function dailyTipFor(d) {
    var day = Math.floor(Date.UTC(d.getFullYear(), d.getMonth(), d.getDate()) / 86400000);
    var n = DAILY_TIPS.length;
    var idx = ((day % n) + n) % n;
    return DAILY_TIPS[idx];
  }
  function refreshDailyTip() {
    var d = new Date();
    var key = d.getFullYear() + '-' + (d.getMonth() + 1) + '-' + d.getDate();
    if (key === tipDayKey) return;
    tipDayKey = key;
    setText($('dailyTip'), dailyTipFor(d));
  }

  /* ---------------- 启动：先探桥接，再定路径 ---------------- */
  function bindLearnControls() {
    var lm = $('learnMasterToggle');
    // 不进 guard：开关自己串行收敛，桥接慢的时候连点也不会被丢弃。
    if (lm) lm.addEventListener('click', function () { switches.learn.tap(); });

    var now = $('learnNowBtn');
    if (now) now.addEventListener('click', guard(function () {
      if (!state.learnEnabled) { toast('姚广孝学习总开关已关', true); return; }
      if (!state.appReady) { toast('App 心跳未就绪，先打开 App', true); return; }
      if (state.reqPending) { toast('上一次请求还在等 App 处理', true); return; }
      return exec(CMD + ' learn-now').then(function (out) {
        var okk = /^OK/m.test(String(out || '').trim());
        toast(okk ? '已请求 App 学习当前界面' : (String(out || '').trim() || '请求失败'), !okk);
        return refreshAll();
      });
    }));

    var imp = $('importLearnBtn');
    if (imp) imp.addEventListener('click', guard(function () {
      if (!state.learnEnabled) { toast('姚广孝学习总开关已关', true); return; }
      return exec(CMD + ' import-learn', 15000).then(function (out) {
        var okk = /^OK/m.test(String(out || '').trim());
        var text = String(out || '').trim().split('\n').pop() || '导入完成';
        toast(text, !okk);
        return refreshAll();
      });
    }));

    var sync = $('syncLearnBtn');
    if (sync) sync.addEventListener('click', guard(function () {
      if (!state.learnEnabled) { toast('姚广孝学习总开关已关', true); return; }
      return exec(CMD + ' sync-learn', 20000).then(function (out) {
        var okk = /^OK/m.test(String(out || '').trim());
        var text = String(out || '').trim().split('\n').pop() || '同步完成';
        toast(text, !okk);
        return refreshAll();
      });
    }));
  }

  function boot() {
    var pill = $('statePill');
    if (pill) { pill.textContent = '连接中'; pill.className = 'pill'; }
    textCache['statePill'] = '连接中';

    // 一次 exec 同时完成：桥接回显探测 + 定位模块目录 + 读版本号（原来串行 3 次往返）。
    var probeCmd = 'echo YGB_READY; for d in /data/adb/modules/yaoguangxiao_boss /data/adb/modules_update/yaoguangxiao_boss; do ' +
      '[ -d "$d" ] && echo "YGB_DIR=$d" && echo "YGB_VER=$(sed -n \'s/^version=//p\' "$d/module.prop" 2>/dev/null)"; done';
    exec(probeCmd, 8000)
      .then(function (out) {
        var text = String(out || '');
        if (text.indexOf('YGB_READY') < 0) throw new Error('桥接无回显');
        logDiag('桥接正常: ' + bridgeLabel);
        var m = text.match(/YGB_DIR=([^\s]+)/);
        if (m) { MODDIR = m[1]; CMD = '/system/bin/sh ' + MODDIR + '/bin/ygb'; }
        var v = text.match(/YGB_VER=([^\s]+)/);
        if (v && v[1]) setText($('verText'), '姚广孝 BOSS ' + v[1]);
        return refreshAll().then(function (res) {
          refreshLogCache()['catch'](function () {});
          return res;
        });
      })
      ['catch'](function (e) {
        if (pill) { pill.textContent = '连接失败'; pill.className = 'pill pill-off'; textCache['statePill'] = '连接失败'; }
        var bar = $('errorBar');
        if (bar && !bar.classList.contains('hidden')) return;
        showError('未能连接模块', '原因：' + (e && e.message ? e.message : '未知'));
      });
  }

  /* ---------------- 日志 / 剪贴板 ---------------- */
  function setLog(text) {
    var t = String(text == null ? '' : text);
    state.logText = t;
    var box = $('logBox');
    if (box) {
      if ('value' in box) box.value = t;
      else box.textContent = t;
    }
  }

  function showLogCard() {
    var card = $('logCard');
    if (card) card.classList.remove('hidden');
  }

  function selectLog() {
    var box = $('logBox');
    if (!box) return;
    if (box.focus) box.focus();
    if (box.select) box.select();
    if (box.setSelectionRange) box.setSelectionRange(0, String(box.value || box.textContent || '').length);
  }

  function fallbackCopy(text) {
    return new Promise(function (resolve, reject) {
      var ta = null;
      try {
        ta = document.createElement('textarea');
        ta.value = text;
        ta.setAttribute && ta.setAttribute('readonly', '');
        if (ta.style) { ta.style.position = 'fixed'; ta.style.left = '-9999px'; ta.style.top = '0'; }
        document.body.appendChild(ta);
        if (ta.focus) ta.focus();
        if (ta.select) ta.select();
        if (ta.setSelectionRange) ta.setSelectionRange(0, text.length);
        var ok = document.execCommand ? document.execCommand('copy') : false;
        if (ta.remove) ta.remove();
        else if (document.body.removeChild) document.body.removeChild(ta);
        ok ? resolve(true) : reject(new Error('剪贴板不可用'));
      } catch (e) {
        if (ta && ta.remove) ta.remove();
        reject(e || new Error('剪贴板不可用'));
      }
    });
  }

  function copyText(text) {
    if (navigator.clipboard && navigator.clipboard.writeText) {
      return navigator.clipboard.writeText(text).then(function () { return true; },
        function () { return fallbackCopy(text); });
    }
    return fallbackCopy(text);
  }

  function refreshLogCache() {
    return exec(CMD + ' logs').then(function (out) {
      var text = String(out || '').trim() || '暂无日志：还没有规则生成/挂载记录。';
      setLog(text);
      return text;
    });
  }

  function copyLogNow() {
    showLogCard();
    var text = state.logText;
    // 没有缓存或只有“暂无日志”占位时先拉一次，避免把占位文案复制走。
    if (!text || text.indexOf('暂无日志') === 0) {
      return refreshLogCache().then(function (t) {
        copyText(t).then(function () {
          toast('日志已复制到剪贴板');
        }, function () {
          selectLog();
          toast('复制失败，已展开日志，可长按全选复制', true);
        });
        return true;
      });
    }
    copyText(text).then(function () {
      toast('日志已复制到剪贴板');
    }, function () {
      selectLog();
      toast('复制失败，已展开日志，可长按全选复制', true);
    });
    // 复制后后台刷新一次，下次拿到最新；不阻塞点击手势。
    refreshLogCache().then(function (t) {
      if (t !== text) setLog(t);
    })['catch'](function () {});
    return Promise.resolve(true);
  }

  /* ---------------- 事件绑定 ---------------- */
  function bindUI() {
    refreshDailyTip();
    initSwitches();
    bindLearnControls();

    var t = $('toggle');
    if (t) t.addEventListener('click', function () { switches.master.tap(); });

    var bt = $('boostToggle');
    if (bt) bt.addEventListener('click', function () { switches.boost.tap(); });

    var add = $('addBtn');
    if (add) add.addEventListener('click', guard(function () {
      var d = cleanDomain($('domainInput').value);
      if (!d) { toast('请输入合法域名，如 ad.example.com', true); return; }
      $('domainInput').value = '';
      return exec(CMD + ' add ' + d, 20000).then(function (out) {
        var okk = /OK/.test(out);
        toast(okk ? ('已添加 ' + d) : '添加失败', !okk);
        return refreshAll();
      });
    }));

    var wb = $('whiteBtn');
    if (wb) wb.addEventListener('click', guard(function () {
      var d = cleanDomain($('whiteInput').value);
      if (!d) { toast('请输入合法域名', true); return; }
      $('whiteInput').value = '';
      return exec(CMD + ' white-add ' + d, 20000).then(function (out) {
        var okk = /OK/.test(out);
        toast(okk ? ('已放行 ' + d) : '操作失败', !okk);
        return refreshAll();
      });
    }));

    var di = $('domainInput');
    if (di) di.addEventListener('keydown', function (e) { if (e.key === 'Enter') add.click(); });

    var clb = $('copyLogBtn');
    if (clb) clb.addEventListener('click', guard(function () { return copyLogNow(); }));

    var actions = document.querySelectorAll('[data-act]');
    for (var i = 0; i < actions.length; i++) {
      (function (btn) {
        btn.addEventListener('click', guard(function () {
          var act = btn.getAttribute('data-act');
          if (act === 'reload') {
            return exec(CMD + ' apply', 20000).then(function () { toast('规则已重新加载'); return refreshAll(); });
          }
          if (act === 'update') {
            toast('正在检查更新…');
            if ($('logCard')) $('logCard').classList.remove('hidden');
            return exec(CMD + ' update', 60000).then(function (out) {
              var text = String(out || '').trim();
              setLog(text || '无输出');
              toast(text.indexOf('OK') === 0 ? '已完成' : '更新未完成，看日志');
              return refreshAll();
            });
          }
          if (act === 'status') {
            return refreshAll().then(function () { toast('状态已刷新'); });
          }
          if (act === 'logs') {
            return copyLogNow();
          }
          if (act === 'restore') {
            return exec(CMD + ' unmount', 15000).then(function () {
              toast('已恢复系统 hosts（重启后仍会挂载）');
              return refreshAll();
            });
          }
        }));
      })(actions[i]);
    }

    boot();
    startAutoRefresh();
  }

  var autoTimer = null;
  function startAutoRefresh() {
    if (autoTimer) return;
    autoTimer = setInterval(function () {
      refreshDailyTip();
      if (document.hidden || busy || state.refreshing || !state.loaded) return;
      // 只刷状态：列表由操作后主动刷新，避免每 6 秒重跑四条命令 + 重建 DOM。
      refreshStatus(true)['catch'](function () { /* 自动刷新失败不打扰操作 */ });
    }, 6000);
  }

  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', bindUI);
  } else {
    bindUI();
  }

  function cleanDomain(v) {
    var d = String(v || '').trim().toLowerCase();
    d = d.replace(/^https?:\/\//, '').replace(/\/.*$/, '');
    if (!/^[a-z0-9*._-]+$/.test(d)) return '';
    return d;
  }
})();
