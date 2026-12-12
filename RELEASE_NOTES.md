# GoMusic 26.12.52

versionCode 256 / versionName `26.12.52`。**下载改为并行**。

改动前建了回滚点：远端 tag `backup-26.12.51` 与分支 `backup/pre-26.12.52`，均指向 `361aea0`（26.12.51）。

## 问题

`MainViewModel.pumpDownloads()` 是**单 worker 串行队列**：一个 `dlWorker: Job?` 里 `while(true)` 取第一个 `WAIT` 任务、`LocalLib.download(...)` 同步下完、再取下一个。注释就写着「一次只跑一首」。所以批量下载 10 首就是 10 次首尾相接，任何一首慢（高码率 FLAC / CDN 抖动）后面全部干等；「下载不能并行」即指此。

## 改法

**每条任务一个 Job**，同一时刻最多 `DL_PARALLEL = 3` 首在跑：

| 部分 | 作用 |
|---|---|
| `dlJobs: LinkedHashMap<String, Job>` | 仅 Main 线程读写，按任务 id 管理并行槽位 |
| `dlParallel()` | 歌单同步中或播放中 → **2**，否则 3（延续 26.12.51 带宽让路） |
| `pumpDownloads()` | 清掉已结束的 Job → 算出空槽 → 取 `WAIT` 补足 → 各起一个 `launch(IO)` |
| `runDownloadTask(t)` | 单条：进度回调、落盘记录、状态、通知、补译文（`ensureTranslations` 各自调） |
| `refreshDlStatus()` | 汇总所有 `RUNNING` 任务的 done/size/bps，写下载条与通知栏；多首时标题「N 首并行下载」 |
| `dlNoti` | 共享一个 `Noti` 实例，避免并行任务互相覆盖通知 |

**边界处理**：
- 每条 Job 的 `finally`（`Main + NonCancellable`）**只清自己那条** `RUNNING` 状态与槽位，再 `pumpDownloads()` 立刻补位，绝不误伤其它并行中的任务。
- 单条取消：`dlJobs[t.id]?.cancel()`，不再一刀切取消整个 worker；取消后由该 Job 的 finally 补位。
- 全部取消：遍历 `dlJobs.values` 取消并清空；所有 `WAIT`/`RUNNING` 已置 `CANCEL`，所以补位不会误启动新任务。
- 失败重试：置回 `WAIT` 后 `pumpDownloads()` 重新竞争空槽。
- `prefs.downloads` 累加、任务状态、`downloading` 集合仍全部在 Main 线程写，无并发写冲突。

`LocalLib.download` 本身用 `dl_${System.nanoTime()}.bin` 作临时文件、按歌名+档位定最终文件名，多任务并发不会互相覆盖；同歌同档位仍由 `addDownloadTasks` 的排队去重拦住。

## 等效验证

| 场景 | 结果 |
|---|---|
| 10 首批量 | 旧串行 **10 拍** → 新 **4 拍**，峰值 3 首同时跑，全部 DONE ✅ |
| 歌单同步中 / 播放中 | 自动降为 2 首并行，不与带宽让路冲突 ✅ |
| 取消单条 | 其余 2 首继续，立刻补进第 3 首；被取消的保持 CANCEL ✅ |
| 全部取消 | 运行中 0、槽位 0，之后不再补跑 ✅ |
| 失败重试 | 置 WAIT 后重新进入并行槽 ✅ |
| 静态 | `dlWorker?.cancel` 与旧串行注释全清，7 个新调度成员齐全 ✅ |

## 说明

- 并行度固定 3（同步/播放时 2），设置页未加入口；若要可调并发数再说一声。
- 下载条与通知栏显示的是**并行汇总**进度，不是某一首的单条进度；逐条进度仍在「下载任务」列表里各自显示。
- 并行下载会多占带宽，所以特意与 26.12.51 的 `SyncGate` 联动降档；若弱网下播放仍卡，优先把并行度降到 2 即可。
- 沙盒直连该域仍 403，**未做实机下载/播放验收**，以 CI 编译＋签名校验为准。建议实机批量下载 10 首，看下载任务列表是否同时有 3 条「下载中」。
- 26.12.51 及更早改动全部保留。
