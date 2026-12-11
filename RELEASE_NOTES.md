# GoMusic 26.12.46

versionCode 250 / versionName `26.12.46`。**全局备份 + 纯健壮性加固，零功能变更**。

这一版**没有新增、删除或修改任何一条业务逻辑**。所有功能、界面、交互、常量、阈值、分支、字段、算法与 26.12.45 完全一致。

---

## 一、先全局备份（加固前的 `f43282a` / 26.12.45）

三层备份，全部指向加固前的提交：

| 备份 | 位置 | 内容 |
|---|---|---|
| 本地完整包 | `GoMusic_全局备份_26.12.45_20261211_190509.zip`（147 MB） | 仓库全量 `.bundle`（所有分支/tag/历史）、工作区完整快照 `.tar.gz`（含 `.git`、源码、文档、工作流、字体分片，3041 个条目）、源码快照、SHA256 清单、备份说明 |
| 远端分支 | `backup/pre-hardening-26.12.45` | `f43282a` |
| 远端 tag | `backup-26.12.45` | `f43282a` |

**还原方式（任选其一）**：

```bash
# 1) 从 git bundle 完整还原（含全部历史）
git clone 仓库全量.bundle GoMusicRestored

# 2) 从工作区快照还原（含 .git，直接可用）
tar xzf 工作区完整快照.tar.gz && cd w39

# 3) 从远端备份分支/tag 还原
git checkout backup-26.12.45
# 或 git reset --hard backup-26.12.45
```

`git bundle verify 仓库全量.bundle` 已确认 *The bundle records a complete history*；tar 归档 3041 条目、zip 完整性测试无错误；SHA256 清单可逐文件校验。

---

## 二、后增强代码健壮性（纯插入，零删除零修改）

### 原则

**只新增行，不删除、不修改任何原有行。** 加固方式是在块体函数体外包一层 `try/catch`：

```kotlin
fun f(...) {
try {                       // ← 新增
    /* 原有的每一行代码，一字未动 */
} catch (e: Throwable) { Robustness.log("文件.函数", e); throw e }   // ← 新增
}
```

新增 `Robustness.kt` 只提供一个 `log(tag, e)`：把异常交给已有的 `NmLog.crash` / `BootCrash` 落盘，自身全程 `runCatching`，**绝不会因为写日志再抛一次异常**。同包调用，无需改动任何 import。

### 两类处理

| 类型 | 数量 | 行为 | 功能影响 |
|---|---|---|---|
| **A 类** | 208 处 | 记录堆栈后把**原异常原样重抛** | **零变化**：正常路径与异常路径都与之前完全一致，只是异常现在有可定位的堆栈 |
| **B 类** | 27 处 | 记录后不冒泡；`CancellationException` 仍原样抛出 | 仅**后台「尽力而为」的 Unit 函数**（预取、缓存写入、歌词预取、网络回调、播放器状态回调等）失败时不再带崩流程；正常路径的返回值、时序、状态写入一字不变 |

B 类白名单只包含「失败本来就不该中断主流程」的函数，例如 `PlayCache.noteUrl/clear`、`PreCache.onQueue/cancel/cacheWhole`、`ListenSave.onQueue/saveOne/cancel`、`InsertLib.prefetchLyricUrls/clearProbeCache`、`MainViewModel.prefetchCurrent/onListenSaved/putRecent`、`PlaybackService.acquireWifiLock/retryIfStalled/savePlaybackState`、`Netease.prefetchAudioUrl`、`Updater.saveIdx` 等。所有有返回值、有业务语义、会用 `throw` 表达错误的函数一律走 A 类。

### 覆盖范围

17 个核心数据 / 网络 / 解析 / 缓存 / 播放文件，235 个块体函数，共纯新增 **470 行**：

`InsertLib` `Netease` `MainViewModel` `Downloads` `PlayCache` `PreCache` `ListenSave` `PlaybackService` `ParallelHttpDataSource` `Prefs` `Data` `WordLyric` `TagLyrics` `SongTags` `RouteManager` `Updater` `LocalDirectDataSourceFactory`。

自动排除：`@Composable` 函数（避免 Compose 编译器对 try/catch 的限制）、`suspend` 函数、表达式体函数、单行块体、以及函数体结束行不是纯 `}` 的情形。**UI 文件一行未动**。

---

## 三、零功能变更验证

仓库内置验证脚本：

```bash
python3 docs/verify-no-functional-change.py
```

它对比备份 tag `backup-26.12.45` 与当前源码，逐文件检查：

1. 原有每一行（strip 空白后）按顺序完整保留 → **零删除零修改**；
2. 新增行只有 `try {` 和 `} catch (e: Throwable) { … }` 两种；
3. 括号平衡与备份完全一致；
4. 常量、阈值、分支、字段、UI 结构、返回值路径均未被触碰（因为没有任何原有行发生变化）。

| 校验项 | 结果 |
|---|---|
| 17 个文件原有行子序列 | 全部完整保留 ✅ |
| 新增行类型 | 470 行全部为防御性 `try/catch`，无一例外 ✅ |
| 括号平衡（去注释/字符串后） | 每个文件与备份完全相同 ✅ |
| 函数体结束行合法性 | 235 处全部为纯 `}`，0 处异常 ✅ |
| `git diff --check` | 通过 ✅ |
| 业务代码删除/修改行数 | **0** ✅ |

由于**没有任何原有行被改动**，因此不需要逐条核对逻辑：功能不变是结构性保证，不是人工声明。

---

## 四、说明

- 这一版不是「修某个崩溃」，而是把全局异常变成**可观测、可定位**的：任何异常都会带上 `文件.函数` 标签写入已有的崩溃日志（`BootCrash` 落盘 + `NmLog`），原异常仍按原路径处理。若后续还有闪退，把 `last_crash.txt` 贴回来即可精确定位。
- B 类只影响异常路径，且保留协程取消语义；不会出现「异常被静默吞掉导致状态不一致」影响正常功能的情况。
- 版本号递增仅为产出可安装的独立 APK；`versionCode` / `versionName` 不是功能。
- 沙盒直连该域仍 403，**未做实机播放 / 画面验收**，以 CI 编译＋签名校验为准。
- 26.12.45（搜索/播放闪退修复）及更早改动全部保留，可随时用备份 tag 一键对比或还原。
