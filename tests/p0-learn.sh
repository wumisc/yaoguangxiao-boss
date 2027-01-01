#!/bin/bash
# P0 靶场：拆旧 adwatch、三开关、导入校验、开机守护轻量化
set -u
ROOT=$(cd "$(dirname "$0")/.." && pwd)
if [ -f "$ROOT/姚广孝BOSS/module.prop" ]; then
  SRC="$ROOT/姚广孝BOSS"
else
  SRC="$ROOT"
fi
cd "$ROOT"
PASS=0; FAIL=0
ok(){ PASS=$((PASS+1)); printf '  \033[32mPASS\033[0m %s\n' "$1"; }
no(){ FAIL=$((FAIL+1)); printf '  \033[31mFAIL\033[0m %s\n' "$1"; }
chk(){ if eval "$2"; then ok "$1"; else no "$1"; fi; }
eq(){ if [ "$2" = "$3" ]; then ok "$1"; else no "$1（实际=$2 期望=$3）"; fi; }

WORK=$(mktemp -d)
MOD="$WORK/mod"
mkdir -p "$MOD"/{bin,lists,state,logs,build}
cp "$SRC/module.prop" "$MOD/"
cp "$SRC/bin/ygb" "$MOD/bin/"
cp "$SRC/bin/adwatch" "$MOD/bin/"
cp "$SRC/service.sh" "$MOD/"
cp "$SRC/customize.sh" "$MOD/"
cp "$SRC/lists/base.txt" "$MOD/lists/"
cp "$SRC/lists/boost.txt" "$MOD/lists/"
cp "$SRC/lists/white.txt" "$MOD/lists/"
: > "$MOD/lists/user.txt"
: > "$MOD/lists/learned.txt"
chmod +x "$MOD/bin/ygb" "$MOD/bin/adwatch"

APPDIR="$WORK/applearn"; mkdir -p "$APPDIR"
export MODDIR="$MOD" APP_LEARN_DIR="$APPDIR"
Y(){ /bin/sh "$MOD/bin/ygb" "$@"; }
BASE_N=$(grep -vcE '^[[:space:]]*(#|$)' "$MOD/lists/base.txt" 2>/dev/null || echo 0)
BOOST_N=$(grep -vcE '^[[:space:]]*(#|$)' "$MOD/lists/boost.txt" 2>/dev/null || echo 0)
EXPECT_RULES=$((BASE_N + BOOST_N))
J(){ python3 -c 'import json,sys; d=json.load(sys.stdin); print(d.get(sys.argv[1],""))' "$1"; }

echo "== 1. 版本与默认开关 =="
eq "module.prop v2.0.0" "$(sed -n 's/^version=//p' "$MOD/module.prop")" "v2.0.0"
eq "versionCode 10200" "$(sed -n 's/^versionCode=//p' "$MOD/module.prop")" "10200"
Y build >/dev/null 2>&1
S=$(Y ui-status)
eq "默认学习总开关开" "$(printf '%s' "$S" | J learnEnabled)" "1"
eq "默认诊断开" "$(printf '%s' "$S" | J diag)" "1"
eq "默认探针开" "$(printf '%s' "$S" | J probe)" "1"
eq "默认深度补扫开" "$(printf '%s' "$S" | J deep)" "1"
eq "默认自动写入开" "$(printf '%s' "$S" | J learnAuto)" "1"
eq "默认自动导入开" "$(printf '%s' "$S" | J importAuto)" "1"
eq "默认 App 学习引擎未接入" "$(printf '%s' "$S" | J appReady)" "0"
eq "联动协议 v2" "$(printf '%s' "$S" | J link)" "2"
eq "规则数与清单一致" "$(printf '%s' "$S" | J rules)" "$EXPECT_RULES"

echo "== 2. 三个开关互不冒充 =="
Y learn-probe-off >/dev/null
S=$(Y ui-status); eq "关探针后 probe=0" "$(printf '%s' "$S" | J probe)" "0"
eq "关探针不影响 deep" "$(printf '%s' "$S" | J deep)" "1"
Y learn-deep-off >/dev/null
S=$(Y ui-status); eq "关深度后 deep=0" "$(printf '%s' "$S" | J deep)" "0"
eq "关深度不影响 probe=0" "$(printf '%s' "$S" | J probe)" "0"
Y learn-probe-on >/dev/null
S=$(Y ui-status); eq "开探针后 probe=1" "$(printf '%s' "$S" | J probe)" "1"
eq "开探针不把 deep 带开" "$(printf '%s' "$S" | J deep)" "0"
Y learn-deep-on >/dev/null
S=$(Y ui-status); eq "开深度后 deep=1" "$(printf '%s' "$S" | J deep)" "1"
Y learn-auto-off >/dev/null
eq "自动写入关" "$(printf '%s' "$(Y ui-status)" | J learnAuto)" "0"
chk "关闭写入留下 learn_auto_off 标记" "[ -f '$MOD/state/learn_auto_off' ]"
Y learn-auto-on >/dev/null
S=$(Y ui-status); eq "自动写入开" "$(printf '%s' "$S" | J learnAuto)" "1"
chk "重新打开写入移除 off 标记" "[ ! -f '$MOD/state/learn_auto_off' ]"

echo "== 3. learn-mode 兼容映射 =="
Y learn-mode off >/dev/null
S=$(Y ui-status); eq "mode off -> probe 0" "$(printf '%s' "$S" | J probe)" "0"
eq "mode off -> deep 0" "$(printf '%s' "$S" | J deep)" "0"
Y learn-mode manual >/dev/null
S=$(Y ui-status); eq "mode manual -> probe 1" "$(printf '%s' "$S" | J probe)" "1"
eq "mode manual -> deep 0" "$(printf '%s' "$S" | J deep)" "0"
Y learn-mode charging >/dev/null
S=$(Y ui-status); eq "mode charging -> deep 1" "$(printf '%s' "$S" | J deep)" "1"

echo "== 3.1 学习总开关与诊断开关 =="
Y learn-master-off >/dev/null
S=$(Y ui-status)
eq "关闭学习总开关" "$(printf '%s' "$S" | J learnEnabled)" "0"
eq "总开关关不影响诊断" "$(printf '%s' "$S" | J diag)" "1"
chk "learn_config 写 false" "python3 -c 'import json,sys; assert json.load(open(sys.argv[1]))[\"learnEnabled\"] is False' '$APPDIR/learn_config.json'"
Y diag-off >/dev/null
eq "关闭诊断" "$(printf '%s' "$(Y ui-status)" | J diag)" "0"
chk "learn_config 写 diag false" "python3 -c 'import json,sys; assert json.load(open(sys.argv[1]))[\"diag\"] is False' '$APPDIR/learn_config.json'"
Y learn-master-on >/dev/null
eq "重新打开学习总开关" "$(printf '%s' "$(Y ui-status)" | J learnEnabled)" "1"
Y diag-on >/dev/null
eq "重新打开诊断" "$(printf '%s' "$(Y ui-status)" | J diag)" "1"
chk "status 能看到学习总开关" "Y status | grep -q '姚广孝学习总开关'"

echo "== 3.2 无 App 数据目录时也能关总开关 =="
NOAPP="$WORK/noapplearn"
OUT=$(APP_LEARN_DIR="$NOAPP" Y learn-master-off 2>&1); RC=$?
chk "无 App 目录关闭返回 OK" "printf '%s' '$OUT' | grep -q '^OK' && [ $RC -eq 0 ]"
eq "无 App 目录状态为关" "$(APP_LEARN_DIR="$NOAPP" Y ui-status | J learnEnabled)" "0"
chk "模块状态文件写入 0" "[ \$(cat \"$MOD/state/learn_master\" 2>/dev/null) = 0 ]"
OUT=$(APP_LEARN_DIR="$NOAPP" Y learn-master-on 2>&1); RC=$?
chk "无 App 目录重新开启返回 OK" "printf '%s' '$OUT' | grep -q '^OK' && [ $RC -eq 0 ]"
eq "无 App 目录重新开启状态" "$(APP_LEARN_DIR="$NOAPP" Y ui-status | J learnEnabled)" "1"

echo "== 3.3 App 已装但未启动：自动补配置 =="
APPDATA="$WORK/appbase"; mkdir -p "$APPDATA"
APP_DATA_DIR="$APPDATA" APP_LEARN_DIR="$APPDATA/files/learn" Y learn-master-off >/dev/null
chk "自动创建 files/learn" "[ -d '$APPDATA/files/learn' ]"
chk "learn_config 写入 false" "python3 -c 'import json,sys; assert json.load(open(sys.argv[1]))[\"learnEnabled\"] is False' '$APPDATA/files/learn/learn_config.json'"
eq "补配置后状态为关" "$(APP_DATA_DIR="$APPDATA" APP_LEARN_DIR="$APPDATA/files/learn" Y ui-status | J learnEnabled)" "0"

echo "== 3.4 App 旧配置 true 不能把 WebUI 的关闭顶回开启 =="
APPDATA2="$WORK/appstale"; mkdir -p "$APPDATA2/files/learn"
cat > "$APPDATA2/files/learn/learn_config.json" <<'EOF'
{"schema":2,"link":2,"learnEnabled":true,"diag":true,"probe":true,"deep":false,"autoImport":true,"autoApply":false,"deepMaxPerDay":1,"thermalLimit":2,"updatedAt":1}
EOF
touch -d '2000-01-01 00:00:00' "$APPDATA2/files/learn/learn_config.json" 2>/dev/null || true
APP_DATA_DIR="$APPDATA2" APP_LEARN_DIR="$APPDATA2/files/learn" Y learn-master-off >/dev/null
# 模拟 App 在 WebUI 关闭后又把旧配置写回 true；旧 mtime 不能压过模块 state。
cat > "$APPDATA2/files/learn/learn_config.json" <<'EOF'
{"schema":2,"link":2,"learnEnabled":true,"diag":true,"probe":true,"deep":false,"autoImport":true,"autoApply":false,"deepMaxPerDay":1,"thermalLimit":2,"updatedAt":1}
EOF
touch -d '2000-01-01 00:00:00' "$APPDATA2/files/learn/learn_config.json" 2>/dev/null || true
rm -f "$MOD/state/learn_master.seed"
eq "旧 true 配置后仍为关" "$(APP_DATA_DIR="$APPDATA2" APP_LEARN_DIR="$APPDATA2/files/learn" Y ui-status | J learnEnabled)" "0"

echo "== 3.5 日志能记录开关动作 =="
Y off >/dev/null 2>&1
Y logs > "$WORK/log.txt" 2>&1
chk "日志记录关闭动作" "grep -q '拦截总开关已关闭' '$WORK/log.txt'"
Y on >/dev/null 2>&1
Y logs > "$WORK/log2.txt" 2>&1
chk "日志记录开启动作" "grep -q '拦截总开关已开启' '$WORK/log2.txt'"
chk "日志命令不为空" "[ -s '$WORK/log2.txt' ]"

echo "== 4. 导入校验 =="
cat > "$APPDIR/learned.tsv" <<'EOF'
ok.example.com	pangle	com.demo	ui	0.9	1
ad.white.com	gdt	com.demo	ui	0.9	2
foo.qq.com	pangle	com.demo	ui	0.9	3
bad_domain	pangle	com.demo	ui	0.9	4
dup.example.com	gdt	com.demo	manifest	0.8	5
dup.example.com	gdt	com.demo	manifest	0.8	6
EOF
printf 'ad.white.com\n' > "$MOD/lists/white.txt"
Y learn-master-off >/dev/null
OUT=$(Y import-learn 2>&1); RC=$?
chk "总开关关时 import-learn 拒绝" "printf '%s' '$OUT' | grep -q '学习总开关已关闭'"
chk "总开关关时不写入 learned" "! grep -qx 'ok.example.com' '$MOD/lists/learned.txt'"
Y learn-master-on >/dev/null
APP_LEARN_DIR="$APPDIR" Y import-learn >/dev/null
chk "正常域名导入" "grep -qx 'ok.example.com' '$MOD/lists/learned.txt'"
chk "白名单不导入" "! grep -qx 'ad.white.com' '$MOD/lists/learned.txt'"
chk "保护域不导入" "! grep -qx 'foo.qq.com' '$MOD/lists/learned.txt'"
chk "无点域名不导入" "! grep -qx 'bad_domain' '$MOD/lists/learned.txt'"
chk "重复只留一条" "[ \$(grep -c '^dup.example.com$' '$MOD/lists/learned.txt') -eq 1 ]"
eq "导入后已确认 2 条" "$(printf '%s' "$(Y ui-status)" | J learned)" "2"
OUT=$(APP_LEARN_DIR="$APPDIR" Y import-learn)
chk "二次导入幂等" "printf '%s' '$OUT' | grep -q '新增 0 条'"
eq "二次导入后仍 2 条" "$(printf '%s' "$(Y ui-status)" | J learned)" "2"
chk "导入时间已落盘" "[ -s '$MOD/state/last_import' ]"
chk "自动写入默认开：导入即重建 hosts 规则" "grep -q ' ok.example.com$' '$MOD/build/hosts'"
chk "module_status.json 已回写" "[ -s '$APPDIR/module_status.json' ]"
eq "module_status totalLearned=2" "$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["totalLearned"])' "$APPDIR/module_status.json")" "2"
eq "module_status newCount=0" "$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["newCount"])' "$APPDIR/module_status.json")" "0"
eq "module_status ok=true" "$(python3 -c 'import json,sys; print(str(json.load(open(sys.argv[1]))["ok"]).lower())' "$APPDIR/module_status.json")" "true"
eq "module_status link=2" "$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["link"])' "$APPDIR/module_status.json")" "2"
eq "module_status autoApply=true" "$(python3 -c 'import json,sys; print(str(json.load(open(sys.argv[1]))["autoApply"]).lower())' "$APPDIR/module_status.json")" "true"

echo "== 5. 旧 adwatch 必须停用 =="
OUT=$(MODDIR="$MOD" /bin/sh "$MOD/bin/adwatch" 2>&1); RC=$?
eq "无 legacy 开关时退出码 0" "$RC" "0"
chk "提示已停用" "printf '%s' '$OUT' | grep -q '已停用'"
chk "不会写 adwatch.pid" "[ ! -f '$MOD/state/adwatch.pid' ]"
chk "service.sh 不再启动 adwatch" "! grep -q 'start_adwatch' '$MOD/service.sh'"
chk "service.sh 守护用 mounted" "grep -q 'ygb\" mounted' '$MOD/service.sh'"
chk "service.sh 有后台自动入库循环" "grep -q 'learn_import_loop' '$MOD/service.sh'"
chk "自动入库用 stat 签名避免空转" "grep -q 'learn.import.sig' '$MOD/service.sh'"
chk "service.sh 不再调用 dumpsys" "! grep -v '^[[:space:]]*#' '$MOD/service.sh' | grep -q 'dumpsys'"

echo "== 6. m12 联动文件 =="
chk "learn_config.json 已同步" "[ -s '$APPDIR/learn_config.json' ]"
eq "learn_config deep=1" "$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["deep"])' "$APPDIR/learn_config.json")" "True"
eq "learn_config autoImport=1" "$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["autoImport"])' "$APPDIR/learn_config.json")" "True"
eq "learn_config 默认 autoApply=1" "$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["autoApply"])' "$APPDIR/learn_config.json")" "True"
Y learn-auto-off >/dev/null
eq "learn-auto-off 写 autoApply=false" "$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["autoApply"])' "$APPDIR/learn_config.json")" "False"
Y learn-auto-on >/dev/null
eq "learn_config autoApply=1" "$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["autoApply"])' "$APPDIR/learn_config.json")" "True"
Y learn-now com.demo.app >/dev/null
chk "learn_request.json 已写" "[ -s '$APPDIR/learn_request.json' ]"
eq "learn_request pkg" "$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["pkg"])' "$APPDIR/learn_request.json")" "com.demo.app"

echo "== 7. customize 版本种子 =="
rm -f "$MOD/state/rules.ver"
( MODPATH="$MOD"; . "$MOD/customize.sh" >/dev/null 2>&1 )
eq "rules.ver 已写入 10200" "$(cat "$MOD/state/rules.ver" 2>/dev/null)" "10200"

echo "== 8. 联动 v2：心跳 / 请求 / 失败回写 =="
cat > "$APPDIR/status.json" <<'EOF'
{"schema":2,"link":2,"appVersion":"0.4.2-m17","running":true,"heartbeatAt":1764300000}
EOF
touch "$APPDIR/status.json"
S=$(Y ui-status)
eq "App 状态新鲜" "$(printf '%s' "$S" | J appFresh)" "1"
eq "App 版本回传" "$(printf '%s' "$S" | J appVersion)" "0.4.2-m17"
eq "无进程时 appReady=0" "$(printf '%s' "$S" | J appReady)" "0"
Y learn-now com.demo.app >/dev/null
S=$(Y ui-status)
eq "学习请求待处理" "$(printf '%s' "$S" | J reqPending)" "1"

OLD_LAST=$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["lastImportAt"])' "$APPDIR/module_status.json")
rm -f "$APPDIR/learned.tsv"
Y import-learn >/dev/null 2>&1
eq "失败保留 lastImportAt" "$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["lastImportAt"])' "$APPDIR/module_status.json")" "$OLD_LAST"
eq "失败 ok=false" "$(python3 -c 'import json,sys; print(str(json.load(open(sys.argv[1]))["ok"]).lower())' "$APPDIR/module_status.json")" "false"

printf 'sync.example.com\tpangle\tcom.demo.ui\t0.9\t1\n' > "$APPDIR/learned.tsv"
OUT=$(Y sync-learn)
chk "sync-learn 导入成功" "printf '%s' '$OUT' | grep -q 'OK 导入完成'"
chk "sync-learn 写入域名" "grep -qx 'sync.example.com' '$MOD/lists/learned.txt'"
eq "sync 后 ok=true" "$(python3 -c 'import json,sys; print(str(json.load(open(sys.argv[1]))["ok"]).lower())' "$APPDIR/module_status.json")" "true"

echo "== 9. mounted 轻量命令 =="
Y mounted >/dev/null 2>&1; RC=$?
eq "未挂载时退出码 1" "$RC" "1"
chk "输出 no" "Y mounted 2>/dev/null | grep -q no"

echo "== 10. v2.0 热路径（导入单 awk / 无换行 JSON / 队列计数） =="
chk "ygb 保留 import 旧实现兜底" "grep -q 'do_import_learn_legacy' '$MOD/bin/ygb'"
Y learn-auto-off >/dev/null
printf '# keep-note\n' >> "$MOD/lists/learned.txt"
printf 'ad.white.com\n*.wild.com\n' > "$MOD/lists/white.txt"
{
  python3 - <<'PY'
for i in range(80):
    print(f"hot{i}.example.org\tsdk\tpkg\tui\t0.9\t1")
PY
  printf 'sub.wild.com\tsdk\tpkg\tui\t0.9\t1\n'
  printf 'wild.com\tsdk\tpkg\tui\t0.9\t1\n'
  printf 'https://url.example.com/a/b\tsdk\tpkg\tui\t0.9\t1\n'
  printf 'hot0.example.org\tsdk\tpkg\tui\t0.9\t1\n'
} > "$APPDIR/learned.tsv"
T0=$(date +%s)
OUT=$(APP_LEARN_DIR="$APPDIR" Y import-learn 2>&1)
T1=$(date +%s)
chk "80 条导入 5 秒内完成（单 awk 合并）" "[ $((T1-T0)) -lt 5 ]"
chk "批量导入新增 81 条" "printf '%s' '$OUT' | grep -q '新增 81 条'"
chk "通配白名单子域不导入" "! grep -qx 'sub.wild.com' '$MOD/lists/learned.txt'"
chk "通配白名单主域不导入" "! grep -qx 'wild.com' '$MOD/lists/learned.txt'"
chk "带协议和路径的域名规范化后导入" "grep -qx 'url.example.com' '$MOD/lists/learned.txt'"
chk "原注释保留" "grep -qx '# keep-note' '$MOD/lists/learned.txt'"
chk "批内重复只留一条" "[ \$(grep -c '^hot0.example.org$' '$MOD/lists/learned.txt') -eq 1 ]"
Y learn-auto-on >/dev/null
printf '{"schema":2,"link":2,"appVersion":"0.5.0-m24","running":true,"heartbeatAt":1}' > "$APPDIR/status.json"
eq "无结尾换行的 status.json 仍能取版本" "$(APP_LEARN_DIR="$APPDIR" Y ui-status | J appVersion)" "0.5.0-m24"
printf '{"schema":2,"link":2,"learnEnabled":true,"diag":false,"probe":true,"deep":true,"autoImport":true,"autoApply":true,"deepMaxPerDay":1,"thermalLimit":2,"updatedAt":1}' > "$APPDIR/learn_config.json"
eq "无结尾换行的 learn_config 仍能取 diag" "$(APP_LEARN_DIR="$APPDIR" Y ui-status | J diag)" "0"
Y diag-on >/dev/null
printf '# pkg\tversion\n\ncom.a.app\t1\ncom.b.app\t2\n' > "$APPDIR/queue.tsv"
eq "队列计数忽略注释与空行" "$(APP_LEARN_DIR="$APPDIR" Y ui-status | J queue)" "2"
printf '# 只有注释\n\n' > "$APPDIR/queue.tsv"
eq "空队列为 0" "$(APP_LEARN_DIR="$APPDIR" Y ui-status | J queue)" "0"

echo
echo "========== P0 靶场: PASS=$PASS FAIL=$FAIL =========="
rm -rf "$WORK"
[ $FAIL -eq 0 ]
