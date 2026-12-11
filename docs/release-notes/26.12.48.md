# GoMusic 26.12.48

versionCode 252 / versionName `26.12.48`。**系统返回改成「界面返回」，只有第一界面才退出应用**。

改动前建了回滚点：远端 tag `backup-26.12.47` 与分支 `backup/pre-26.12.48`，均指向 `398ec5c`（26.12.47）。

## 问题

过去按系统返回时，只有 `MainScreen` 的四个条件式 `BackHandler` 和部分弹层自带的 `BackHandler` 会响应：

- 首页 / 我的 / 搜索 / 资料库 / 社交这**五个底栏页本身没有任何 handler**；
- 更新弹窗（`UpdateScreen`，在 MainActivity 最外层）、录制历史（`RecorderHistoryScreen`）也是整页覆盖但没有挂 handler。

于是在这些界面按返回，Compose 的 `OnBackPressedDispatcher` 里没有 enabled callback，**系统默认直接 finish Activity → 退出应用**，而不是退回上一个界面。

## 改法

在 `MainActivity.setContent` 里挂两层返回处理，利用 `OnBackPressedDispatcher` 的 **LIFO（后注册先响应）**：

| 层 | 位置 | enabled | 作用 |
|---|---|---|---|
| **A 高优先级** | `MainScreen(vm)` **之后**注册 | 仅 `vm.hasBareOverlay` | 只处理没有自带 handler 的裸覆盖层：更新弹窗、录制历史 |
| **B 兜底（最低）** | `MainScreen(vm)` **之前**注册 | 恒 `true` | 调 `vm.onSystemBack()` 逐层「界面返回」；返回 `false` 才 `finish()` |

因为 B 注册最早 → 优先级最低，`MainScreen` 的四个专用 handler、以及所有 `GoSheet` / `PlayerCardSheet` / `WebViewUi` / `RecorderScreen` / `PlayerMoreSheet` / 全量列表页自带的 handler 都注册得更晚、优先响应。**既有返回行为一行未改**：播放器内页→封面→收起、详情页栈、歌手「查看所有」全量列表、WebView 页内 `goBack`、MV 关闭、输入法收起（IME 在 window 层先消费返回，不会被抢）。

A 之所以要单独一层且注册最晚：更新弹窗 / 录制历史盖在播放器上时，若只靠 B，会被 MainScreen 的播放器 handler 抢走，变成「按返回先收起播放器而不是关弹窗」。A 只在裸覆盖层打开时 enabled，不会抢 GoSheet 等自带 handler 的弹层。

`vm.onSystemBack()` 的逐层顺序（**一次只退一层**）：

1. 裸覆盖层（更新弹窗 → `closeUpdate()` 一并清进度 / 录制历史）
2. 播放器（内页 → 封面 → 收起）
3. 二级页面栈 / 歌手页「查看所有」全量视图（复用 `popPage()`）
4. 非首页底部 Tab（我的 / 搜索 / 资料库 / 社交）→ `chooseTab3(TAB3_HOME)` 回首页
5. **第一界面**（首页且以上皆空）→ 返回 `false` → `finish()` 退出应用

「第一界面」= `tab3 == TAB3_HOME` 且无播放器、无栈、无全量视图、无覆盖层。首页内部的 NavRail 五个分类（`tab`）视为同一界面的分段，不算独立一层，因此在首页任意分类按返回都是退出，符合「第一界面系统返回即为退出」。

## 等效验证（12 组状态机）

| 场景 | 返回序列 |
|---|---|
| ① 第一界面（首页） | 按 1 次 → `finish()` 退出 ✅ |
| ②③④⑤ 搜索 / 我的 / 资料库 / 社交 Tab | 第 1 次回首页，第 2 次退出 ✅ |
| ⑥ 搜索 Tab + 2 层详情页栈 | pop → pop → 回首页 → 退出 ✅ |
| ⑦ 搜索 Tab + 播放器歌词页 | 内页→封面 → 收起 → 回首页 → 退出 ✅ |
| ⑧ 更新弹窗盖在播放器上 | **先关弹窗**（不误伤播放器）→ 内页→封面 → 收起 → 退出 ✅ |
| ⑨ 录制历史盖在播放器上 | 先关录制历史 → 收起播放器 → 退出 ✅ |
| ⑩ GoSheet 设置弹层 + 我的 Tab | 先关弹层（自带 handler 优先）→ 回首页 → 退出 ✅ |
| ⑪ WebView 页内可回退 2 页 | `goBack` ×2 → 回首页 → 退出 ✅ |
| ⑫ 歌手全量列表 + 详情页 | 全量→概览 → pop → 退出 ✅ |

静态检查：`B(兜底) < MainScreen < A(裸覆盖层)` 的注册顺序成立；`finish()` 只在 `onSystemBack()` 返回 `false` 时调用；两个文件括号平衡与 26.12.47 完全一致。

## 说明

- 从非首页 Tab 返回一律**先回首页**，再按一次才退出；这是「界面返回」的层级，不是双击退出确认。
- 弹层自身的返回语义（如「更多」菜单子页先退、WebView 页内回退）完全保留，因为它们的 handler 优先级更高。
- 输入法弹出时系统返回仍先收起键盘（IME 在 window 层消费），26.12.15 修的平板输入法闪退不受影响。
- 沙盒直连该域仍 403，**未做实机手势/画面验收**，以 CI 编译＋签名校验为准。建议实机走一遍：我的页按返回 → 应回首页；首页按返回 → 退出；打开更新弹窗时按返回 → 只关弹窗。
- 26.12.47 及更早改动全部保留。
