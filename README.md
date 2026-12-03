# 母题库工作台 · 安卓打包说明

> 按《母题库语义识别设计方案》第 11 章搭的第 1 步工程：**Android 壳 + JS 桥 + llama.cpp JNI + GitHub Actions 出包**。
> 这份文档只讲“文件放哪、怎么出包、怎么在手机上跑起来”，没有评测内容。

## 0. 这个包能做什么、还不能做什么

**现在能做**：装 APK → 导入 GGUF → 加载 → 在「我的 → 本地模型」页点“自检判定”→ 走完整判定链路（讲次 → 母题 → 命中）。

**识别内核已经不是关键词/召回方案了**：`index.html` 里的旧引擎（bigram 特征、知识点投票、母题相似度）不再进入判定路径，只保留为数据结构和“改判”交互的实现细节。现在的判定完全由本地模型完成，分两步走：

- **第 1 步 选讲次**：系统提示里常驻一份“讲次清单”（`chapter` 字段聚合而成，很小），模型给出 `{"id":N}`，0 表示不属于任何讲。
- **第 2 步 选母题**：把该讲的母题（每片 ≤ 60 条）连题目一起给模型，模型在该片内选一条。

讲次清单属于固定前缀，llama.cpp 侧 KV 只 prefill 一次；之后每题只算题干。题库增删改时前缀自动重建（`E.sem.libSig()` 变即重建）。

## 1. 文件清单：每个文件放哪个目录

仓库根目录就是本压缩包的根，照着往下放即可。

| 文件 | 放到仓库的这个位置 |
|---|---|
| `settings.gradle.kts` | 仓库根 `/settings.gradle.kts` |
| `build.gradle.kts` | 仓库根 `/build.gradle.kts` |
| `gradle.properties` | 仓库根 `/gradle.properties` |
| `.gitignore` | 仓库根 `/.gitignore`（注意是隐藏文件） |
| `README.md` | 仓库根 `/README.md` |
| `.github/workflows/android.yml` | `/.github/workflows/android.yml` |
| `.github/workflows/unpack.yml` | `/.github/workflows/unpack.yml`（上传 zip 后自动解包） |
| `app/build.gradle.kts` | `/app/build.gradle.kts` |
| `app/proguard-rules.pro` | `/app/proguard-rules.pro` |
| `app/src/main/AndroidManifest.xml` | `/app/src/main/AndroidManifest.xml` |
| `app/src/main/assets/index.html` | `/app/src/main/assets/index.html` ← **你的单文件应用** |
| `app/src/main/assets/models/README.txt` | `/app/src/main/assets/models/README.txt` |
| `app/src/main/cpp/CMakeLists.txt` | `/app/src/main/cpp/CMakeLists.txt` |
| `app/src/main/cpp/llama_jni.cpp` | `/app/src/main/cpp/llama_jni.cpp` |
| `app/src/main/java/com/example/motibank/MainActivity.kt` | 同名路径 |
| `app/src/main/java/com/example/motibank/ModelActivity.kt` | 同名路径 |
| `app/src/main/java/com/example/motibank/llm/LlamaEngine.kt` | 同名路径 |
| `app/src/main/java/com/example/motibank/llm/ModelRepository.kt` | 同名路径 |
| `app/src/main/java/com/example/motibank/llm/GgufMeta.kt` | 同名路径 |
| `app/src/main/java/com/example/motibank/llm/PromptBuilder.kt` | 同名路径 |
| `app/src/main/java/com/example/motibank/web/LocalAIBridge.kt` | 同名路径 |
| `app/src/main/java/com/example/motibank/util/Sha256.kt` | 同名路径 |
| `app/src/main/java/com/example/motibank/util/Memory.kt` | 同名路径 |

压缩包里**没有**、需要 CI 自己拉的东西：`app/src/main/cpp/third_party/llama.cpp`（工作流里 `git clone`）。

压缩包里**永远不该有**的东西：任何 `.gguf`、`keystore`、`local.properties`。

## 1.5 母题涨到几千条时，为什么还放得下

全库塞提示词只适用于几十条。分层后：

| 母题总量 | 讲次数 | 每讲平均 | 第 1 步提示词 | 第 2 步提示词 |
|---|---|---|---|---|
| 71 条 | 13 | 5 条 | 约 300 字 | 约 200 字 |
| 1000 条 | ~150 | 7 条 | 约 2.5k 字 | 约 300 字 |
| 3000 条 | ~300 | 10 条 | 约 5k 字（前缀，只算一次） | 约 400 字 |

约束只有两条，都在 `E.sem` 里可调：

- 讲次数上限 `MAX_CHAPTERS = 290`（受 GBNF 文法 0..N 限制，超过 290 讲需先合并章节命名）。
- 单片上限 `PAGE = 60` 条；某讲超过 60 条会自动切片，模型逐片判、命中即停。

**代价说清楚**：第 2 步那点目录是每题都要重新 prefill 的（不是前缀）。讲越大，单题越慢；把讲拆细（每讲 10~20 条）是让识别变快的最直接办法。

## 2. 手机上把代码弄进仓库（三选一，都不用手动挨个传文件）

### 方式 0：只传一个 zip，让 Actions 帮你拆（最省事，零 App）

1. GitHub 网页新建空仓库（不勾 README，保持空仓库）。
2. 仓库首页 → **Add file → Upload files** → 选手机下载目录里的 `母题库_安卓打包工程.zip` → **Commit changes**。
3. 打开 **Actions** 标签，等 `unpack-zip` 跑完（约 30 秒）：zip 被解开成正常目录、自动删除、自动提交。
4. 解压完去 **Actions → android-apk → Run workflow** 手动点一次出 APK（机器人用 `GITHUB_TOKEN` 提交，GitHub 不会因此自动触发下一个工作流，这是平台设定）。

第一次必须先有这个工作流文件。若仓库还是空的、只有 zip 一个文件，就在第 2 步之前先建 `.github/workflows/unpack.yml`（网页 **Add file → Create new file**，文件名填 `.github/workflows/unpack.yml`，内容照抄压缩包里那份）。

以后每次改版，同样只传一个新 zip 覆盖，剩下的它自己干。

### 方式 1：Termux 一把梭（一条命令解压全部）

```bash
pkg install git unzip -y
git clone https://github.com/<你的用户名>/motibank.git
cd motibank
unzip -o ~/storage/downloads/母题库_安卓打包工程.zip -d .
git add -A && git commit -m "init" && git push
```

### 方式 2：GitHub Codespaces（网页里拖文件夹）

仓库 → **Code → Codespaces → Create**，在左侧文件树把 zip 拖进去，终端里 `unzip 母题库_安卓打包工程.zip && rm *.zip`，再 `git commit -am init && git push`。

## 2. 手机上把仓库建起来

### 方式 A：Termux（推荐，最省事）

```bash
pkg install git unzip -y
git clone https://github.com/<你的用户名>/motibank.git
cd motibank

# 把压缩包解压到这里（注意结尾的 . ）
unzip -o ~/storage/downloads/母题库_安卓打包工程.zip -d .

git add -A
git commit -m "init: android shell + llama.cpp"
git push
```

### 方式 B：GitHub 网页版

手机浏览器打开仓库 → `Add file` → `Upload files`。网页端一次只能选文件，**不能选文件夹**，所以要么：

- 用 `Create new file` 手动输入带斜杠的路径（`app/src/main/java/com/example/motibank/MainActivity.kt`），斜杠会自动建目录 —— 21 个文件要点 21 次；
- 或者先装个支持“上传目录”的第三方客户端。

**建议用方式 A。**

> 如果 `push` 报权限错误，先把 GitHub 的 Personal Access Token 配进 `git remote`：
> `git remote set-url origin https://<token>@github.com/<用户名>/motibank.git`

## 3. 出 APK

1. 仓库页 → **Actions** → 左侧 `android-apk` → **Run workflow** → 选 `main` → Run
2. 等 **10~15 分钟**（第一次要编译整个 llama.cpp）
3. 往下滚到 **Artifacts** → 下载 `motibank-apk.zip`
4. 解压得到 `app-release.apk`

APK 体积预期 **8~14MB**（壳 + HTML + llama.cpp 原生库），不含模型。

签名用的是 debug 签名，所以直接能装，不需要你配 keystore。

## 4. 手机上装 + 导入模型

1. 装 APK（首次会提示“允许安装未知来源应用”）
2. 打开会出现 `还没有本地模型` 弹窗 → 点 **去导入**；关掉弹窗后，进「我的」页找到 **本地模型（离线判定）** 卡片
3. 点卡片里的 **导入 GGUF** → 系统文件选择器里找到你的 `.gguf`（放 `Download` 目录最方便）
4. 复制开始，2.8GB 大概 **3~8 分钟**，中间别切后台
5. 回到列表 → 点 **加载**（10~40 秒），看到 `引擎信息：{"nCtx":4096,...}` 就成了
6. 点 **自检判定** → 应当输出 `{"id":1,"conf":0.9x}`

## 5. 模型从哪来（不进仓库）

| 档位 | 文件 | 体积 |
|---|---|---|
| 4B（推荐，8GB 以上内存） | `Qwen3.5-4B-Q4_K_M.gguf` | 2.74GB |
| 0.3B（小内存/只想先跑通） | `MNN-Pocket-0.3B-Instruct-Q4_1.gguf` | 192MB |

下载直链：

```
https://hf-mirror.com/unsloth/Qwen3.5-4B-GGUF/resolve/main/Qwen3.5-4B-Q4_K_M.gguf?download=true
https://hf-mirror.com/taobao-mnn/MNN-Pocket-0.3B-GGUF/resolve/main/MNN-Pocket-0.3B-Instruct-Q4_1.gguf
```

下完直接用文件管理器打开一次确认大小对不对，再进 App 导入。

## 6. 手机上的入口怎么用

- App 启动直接加载 `index.html`
- **「我的」页多了一张卡片：本地模型（离线判定）**，在「DeepSeek 设置」上方。里面有：状态、已导入模型下拉框、`导入 GGUF / 加载 / 卸载 / 自检判定` 四个按钮、输出区。这是直接改 `index.html` 加的，不是浮层。
- 页面里还多了两个全局对象：
  - `window.LocalAI`：`getStatus / listModels / importModel / loadModel / unload / judge / propose / embed / cancel`，全部返回 Promise
  - `window.AndroidShell`：`openModelManager() / recommendModel() / totalRamMb()`
- 后续第 2~4 步在 `index.html` 里写 `MT_SEM.recognize` 时，直接 `await window.LocalAI.judge({...})` 即可，不用再动物理层

`judge` 的入参格式：

```js
await window.LocalAI.judge({
  question: "若 f(x)=x²-4x+1, x∈[-1,4]，求值域",
  ask: "求值域",
  candidates: [
    { name:"二次(型)函数值域", structure:"interval,extreme", triggers:"含x²；给定闭区间" },
    { name:"复合函数定义域",   structure:"composite",        triggers:"含 f(g(x))" }
  ]
})
// → { raw: '{"id":1,"conf":0.92}', elapsedMs: 2140 }
```

## 7. 常见报错对照

| 现象 | 原因 / 处理 |
|---|---|
| Actions 报 `缺少 third_party/llama.cpp` | 工作流里 clone 那步失败（网络/仓库名）。重跑一次即可 |
| Actions 报 NDK 找不到 | 工作流里 `ndk;27.2.12479018` 与 `app/build.gradle.kts` 的 `ndkVersion` 必须一字不差 |
| 装包报 `INSTALL_FAILED_UPDATE_INCOMPATIBLE` | 手机上还有旧版（不同签名），先卸载再装 |
| 加载失败、日志无输出 | 看 `adb logcat -s MotibankLLM`；没有 adb 就看是否内存不足 |
| 报 `unknown architecture` / `failed to load model` | 选错文件了：要 `qwen35` 或 `qwen3` 架构的 `.gguf`，不是 safetensors、不是 mmproj |
| 导入后提示“架构为空” | 同上，文件不是 GGUF 或头部损坏 |
| 自检没输出 | 上下文不够或被 OOM 打断，换更小档位（0.3B）试 |

## 8. 和设计文档的三处偏差（有意为之）

1. **模型导入走原生页**：`LocalAI.importModel()` 会回 `E_NEED_UI` 并拉起原生导入页，因为 SAF 必须在 Activity 里发起；其余方法都严格按 §7.2 的契约实现。
2. **声明了 INTERNET 权限**：`index.html` 里还留着可选的 DeepSeek 调用；本地判定链路完全不联网，不想要就删掉 `AndroidManifest.xml` 里那一行。
3. **`index.html` 只加了一张卡片**：在「我的」页、「DeepSeek 设置」上方插了 `本地模型（离线判定）` 卡片 + 一段自包含脚本（约 120 行，全部挂在 `window.LocalAI` 上）。原页面逻辑、`mt.*` 数据、组卷/试卷全部没动。`MT_SEM` 检索层仍是第 2~4 步的活。

## 9. 想改的地方

| 想改什么 | 改哪里 |
|---|---|
| 应用名 | `app/src/main/AndroidManifest.xml` 的 `android:label` |
| 包名 | `app/build.gradle.kts` 的 `applicationId` 与 `namespace`（同时改 Kotlin 目录与包声明） |
| 上下文长度 | `LlamaEngine.kt` 里的 `DEFAULT_CTX`（4096；讲次清单很小，一般够用） |
| 线程数 | `LlamaEngine.defaultThreads()` |
| 判定提示词 / GBNF | `PromptBuilder.kt` |
| 页面 | `app/src/main/assets/index.html`（本地模型卡片搜 `localModelCard`，脚本在最末尾） |
