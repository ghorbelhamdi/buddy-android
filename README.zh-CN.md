<p align="center">
  <img src="docs/banner.png" alt="Buddy：在 Android 手机的聊天气泡里使用 AI 智能体" width="100%">
</p>

<p align="center">
  <a href="https://github.com/ghorbelhamdi/buddy-android/releases/latest"><img src="https://img.shields.io/github/v/release/ghorbelhamdi/buddy-android?style=for-the-badge&label=release" alt="最新版本"></a>
  <a href="https://github.com/ghorbelhamdi/buddy-android/releases"><img src="https://img.shields.io/github/downloads/ghorbelhamdi/buddy-android/total?style=for-the-badge" alt="下载次数"></a>
  <a href="https://f-droid.org/packages/app.buddy.assistant/"><img src="https://img.shields.io/f-droid/v/app.buddy.assistant?style=for-the-badge&logo=fdroid&logoColor=white" alt="F-Droid 上的 Buddy"></a>
  <img src="https://img.shields.io/badge/Android-11%2B-3DDC84?style=for-the-badge&logo=android&logoColor=white" alt="Android 11 及以上">
  <a href="https://www.producthunt.com/products/buddy-20"><img src="https://img.shields.io/badge/Product_Hunt-Buddy-DA552F?style=for-the-badge&logo=producthunt&logoColor=white" alt="Product Hunt 上的 Buddy"></a>
  <a href="https://glama.ai/mcp/servers/ghorbelhamdi/buddy-android"><img src="https://glama.ai/mcp/servers/ghorbelhamdi/buddy-android/badges/score.svg" alt="Glama 上的 Buddy MCP 服务器" height="28"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-Apache_2.0-blue?style=for-the-badge" alt="许可证：Apache-2.0"></a>
</p>

<p align="center">
  <a href="https://trendshift.io/repositories/289557"><img src="https://trendshift.io/api/badge/repositories/289557" alt="Trendshift 上的 Buddy" width="250" height="55"></a>
</p>

<div align="center">

[English](README.md) | 简体中文

</div>

# Buddy

**一个悬浮在屏幕上的聊天气泡，让 AI 智能体帮你操作 Android 手机。**

打字或说话，告诉它要做什么，比如“回复小王说我要迟到了”。Buddy 会读取屏幕内容，点按、输入，把事情做完。发送、发布、购买或删除之前，它会先问你。

模型可以直接在手机上离线运行，也可以用自己的 API 密钥接入 DeepSeek 等服务。支持的智能体有 Claude Code、Codex、OpenCode、Antigravity、Grok、GitHub Copilot、Pi、Mistral Vibe、Muse Code 和 Hermes。它们都在应用内的小型 Linux 里运行，不需要电脑、adb 或 root。

<p align="center"><a href="https://github.com/ghorbelhamdi/buddy-android/releases/latest/download/buddy.apk"><b>下载 APK</b></a> · <a href="https://f-droid.org/packages/app.buddy.assistant/">F-Droid</a> · <a href="https://ghorbelhamdi.github.io/buddy-android/">网站</a> · Android 11 及以上，64 位</p>

> Buddy 日常使用没有大问题，但有些地方还比较粗糙。测试最多的手机是一加 12。这是一个独立项目，与 Anthropic、OpenAI、Google、xAI、GitHub 以及其他智能体背后的公司没有关联。

## 在手机上离线运行 Qwen4 35B-A3B

Buddy 可以直接在手机上运行 Qwen4 35B-A3B，开着飞行模式也能用。你输入的和给它看的内容都不会离开手机。它能操作应用、运行命令，也能开发小型 Android 应用（第一次开发应用时要联网下载一次构建工具）。

<p align="center">
  <a href="https://youtu.be/-6bVJiMW05o"><img src="docs/images/qwen4-offline.gif" alt="手机上的 Qwen4 打开飞行模式，然后构建、安装并测试一个骰子应用" width="320"></a><br>
  <sub>手机上的 Qwen4 打开飞行模式，然后构建、安装并测试一个应用。等待的部分已加速，画面上有标注。<a href="https://youtu.be/-6bVJiMW05o">未剪辑版（YouTube）</a></sub>
</p>

下载之前，请先看看这些限制：

| | |
|---|---|
| **手机** | 只在一台骁龙 8 Gen 3、16 GB 内存的手机上测试过。其他手机也可以试，Buddy 会在下载前提醒你 |
| **存储** | 下载 31 GB，另外还要留出 0.5 GB |
| **内存** | 运行时占用约 6～7 GB |
| **速度** | 在上述手机上，读取约 55 token/s（最高 58），生成约 9 token/s（最高 13） |
| **版本** | GitHub 版 Buddy，2.9.0 及以上版本。**F-Droid 版不含 Qwen4** |

它比云端模型慢得多，也更容易出错，长任务尤其明显。它只能处理文字，看不了图片。手机发热时会降速，太热就暂停，凉下来再继续。它适合离线使用或在意隐私的场合，不适合追求速度。

设置步骤：

1. 在“设置 → 智能体与模型”里安装 OpenCode。本机模型都通过它使用。
2. 打开“添加连接 → 本机”，找到 Qwen4 35B-A3B，点“获取”。请用 Wi-Fi 下载。如果中断，再点一次就会接着下。
3. 下载完成后，“运行于”保持“自动”，再到同一页的“预加载”里选择“操作手机的对话”或“使用 Linux 工具的对话”。预加载要几分钟，只需做一次。不预加载的话，第一次回答就得等这么久。
4. 新建一个 OpenCode 对话，点输入框里的模型名，在“本机”下选择 Qwen4 35B-A3B。

Qwen4 运行在 Buddy 自己的开源引擎 [Buddy Engine](https://github.com/ghorbelhamdi/buddy-engine) 上。这个模型由很多小的“专家”组成，引擎把常用的专家留在内存里，其余的用到时再从存储读取。详细说明见 [docs/QWEN4.md](docs/QWEN4.md)（英文）。

也有小一些的模型：Gemma 4 和 Qwen3.5（1.2～5.2 GB），用 llama.cpp 在 NPU（骁龙 8 Gen 2 及更新的芯片）、GPU 或 CPU 上运行。它们适合查看电量、定个计时器这类简单请求，做长任务不可靠。你还可以添加自己的 GGUF 模型。

## 使用 DeepSeek 或其他服务

如果你有 DeepSeek 的 API 密钥，可以在 OpenCode 里使用它的模型：

1. 打开“设置 → 智能体与模型 → 添加连接 → API 密钥”，选择 DeepSeek，粘贴密钥。接口地址已经填好。
2. 保存后，Buddy 会列出可用的模型，并测试模型能不能回答、能不能调用工具。不能调用工具的模型无法操作手机。
3. 新建一个 OpenCode 对话，点输入框里的模型名，选择 DeepSeek 的模型。

其他服务如果提供 OpenAI 或 Anthropic 格式的接口，可以通过“其他服务”添加。费用由服务商按用量收取。密钥加密保存在手机上，智能体读不到。

模型也可以放在自己的电脑上，用 Ollama、LM Studio 或 llama.cpp 运行，然后在“添加连接 → 服务器”里填电脑的局域网地址。

## 在中国大陆下载

打开“设置 → 智能体与模型 → 下载服务器”，选择 USTC（中科大）、TUNA（清华）或 Aliyun（阿里云）。之后各部分的下载来源是：

| 下载内容 | 来源 |
|---|---|
| Buddy 的 Linux 系统和软件包 | 你选的 Alpine 镜像 |
| 用 npm 安装的智能体：OpenCode、Codex、Copilot、Pi | npmmirror |
| Buddy 列表里的本机模型（包括 Qwen4），以及语音输入模型 Parakeet（不支持中文） | ModelScope（魔搭），需要 Buddy 3.1.1 及以上版本；失败时再试 Hugging Face |

系统镜像和模型下载后都会核对 SHA-256，Linux 软件包会验证签名。

最好在安装智能体之前就选好：第一次打开 Buddy 时，先点设置向导右上角的“跳过”，选好下载服务器，再到“设置”的“初始设置”卡片里点“打开分步指南”，继续安装。

有两个模型文件是 Buddy 自己制作的，放在 ModelScope 国际站：

- [Qwen4-35B-A3B-buddy-experts](https://www.modelscope.ai/models/ghorbelhamdi/Qwen4-35B-A3B-buddy-experts)：Qwen4 的 2-bit 专家文件
- [gemma-4-E2B-buddy-GGUF](https://www.modelscope.ai/models/ghorbelhamdi/gemma-4-E2B-buddy-GGUF)：为操作手机训练的 Gemma 4 E2B

下面这些不经过上述镜像和 ModelScope：

- Buddy 的安装包：从 GitHub 或 F-Droid 下载。Qwen4 用的 Buddy Engine 已经包含在 GitHub 版安装包里。
- 其他本机模型用的 llama.cpp，以及 Parakeet 用的 sherpa-onnx：从 GitHub 下载。
- 你用链接添加的模型：只从 Hugging Face 下载。也可以先用浏览器下载 GGUF 文件，再从手机里添加。
- 不通过 npm 安装的智能体：从各自的官方来源下载。
- 开发 Android 应用时用的部分构建工具：从 Google 的 dl.google.com 下载。

镜像只管下载，不管智能体背后的在线服务。那些服务用不了时，可以改用 API 服务或本机模型。

## 能做什么

| | |
|---|---|
| **操作应用** | 消息、购物、智能家居、系统设置等大多数应用都能操作。银行、支付等应用可能会对它隐藏内容。它工作时，你可以随时补充要求。 |
| **动手前先问** | 发送、发布、购买或删除之前会弹出卡片，你可以批准、拒绝或修改。 |
| **教你操作** | 说“教我打开深色模式”，它会一步步指出位置，等你自己点。 |
| **后台模式** | 智能体在另一块看不见的屏幕上操作应用，你照常用手机，也可以在对话里看实时画面。只需用手机自带的“无线调试”设置一次，不需要电脑。 |
| **后台浏览器** | 在 Buddy 里打开网页，不占用屏幕，锁屏时也能用。需要登录或输入验证码时会交给你，它不会替你输入密码。 |
| **通知规则** | 比如“有顾客问营业时间，就把时间发给他”。可以每次先问你，可以倒计时后自动发（中途能停），也可以直接发。 |
| **例行任务** | 把智能体做过的步骤存下来，下次几秒钟就能重做。姓名、时间这类会变的内容，运行时再填。该问你的地方照样会问。 |
| **团队** | 一个对话里可以有多个智能体，各用各的模型，分工完成任务。 |
| **记忆** | 说“记住这个”，以后的对话也会知道。默认关闭，在“设置 → 工具与连接 → 技能”里打开 memory。笔记是纯文本，可以查看、修改和删除。 |
| **Hindsight** | 在你自己的 [Hindsight](https://github.com/vectorize-io/hindsight) 服务器上保存跨对话记忆。可选，默认关闭。[说明](#跨对话记忆) |
| **做梦** | 夜间充电时，本机模型会翻看你的对话，记住关于你的重要信息。可选，默认关闭。[说明](#跨对话记忆) |
| **开发应用** | 在对话里打开“Linux 工具”，说“做一个计算器应用”，它会直接在手机上构建出 APK。GitHub 版还会帮你安装。 |
| **文件** | 浏览 Buddy 的 Linux，传入文件，取出智能体做好的东西。也可以给对话指定一个项目文件夹。 |
| **电脑和手表** | 在电脑浏览器里接着用手机上的对话。在 Wear OS 手表上说话、看进度、回答问题。 |
| **MCP 服务器** | Buddy 操作手机的工具也以本地 MCP 服务器的形式提供，其他客户端可以直接连接，或通过 [mcp-bridge](mcp-bridge) 用 stdio 接入。 |

<table>
  <tr>
    <td width="33%" align="center"><img src="docs/screens/chats.jpg" alt="对话列表"><br><sub>不同智能体的对话</sub></td>
    <td width="33%" align="center"><img src="docs/screens/chat.jpg" alt="对话界面，工具调用折叠成一行"><br><sub>工具调用折叠成一行</sub></td>
    <td width="33%" align="center"><img src="docs/screens/settings.jpg" alt="设置页面"><br><sub>设置和主题</sub></td>
  </tr>
</table>

截图是英文界面。Buddy 有简体中文，默认跟随系统语言。

## 跨对话记忆

让 Buddy 记住事情有三种方式，默认都关闭，可以单独用，也可以一起用。

| | 作用 | 保存在哪里 |
|---|---|---|
| **记忆技能** | 记住你让它记的内容：“记住这个” | 手机上的纯文本笔记 |
| **Hindsight** | 智能体回答前，先查找与你的消息相关的记忆，并在对话时保存。所有智能体都能用，轻量模式下也可以 | 你自己的 [Hindsight](https://github.com/vectorize-io/hindsight) 服务器 |
| **做梦** | 22:00 到 7:00 之间，手机充电且你不使用时，本机模型会挑出你说过的、关于你的长期信息，并保留你的原话 | 你的 Hindsight 服务器；没有服务器或无法访问时，保存到记忆技能的笔记 |

**设置 Hindsight：** 打开“设置 → 工具与连接 → 记忆”，填写服务器地址、记忆库名称和 API 密钥（如果有）。手机要能访问这个地址，可以在家里的网络中，也可以通过 Tailscale 等 VPN。

**设置做梦：** 在同一个页面。它需要一个本机模型，还需要开启 Hindsight 或记忆技能。点“立即做梦”可以马上运行。小模型有时会选错：在电脑上用 50 条消息测试，23 条该记的，Gemma 4 E2B 找到了 20 条，另外多记了 7 条；Qwen3.5 2B 找到了 15 条，多记了 4 条。

Hindsight 和做梦都不会使用无痕对话，也会略过看起来像密码、密钥或银行卡号的内容（但不能保证识别出所有敏感信息）。在 Buddy 中删除对话，不会删除服务器已经记住的内容。更多说明见[使用指南](docs/GUIDE.md)（英文）。

## 安装

需要 64 位手机，Android 11 及以上。

1. 下载 [buddy.apk](https://github.com/ghorbelhamdi/buddy-android/releases/latest/download/buddy.apk) 并打开，或者从 [F-Droid](https://f-droid.org/packages/app.buddy.assistant/) 安装。
2. 如果 Android 询问，允许浏览器安装应用。如果被 Google Play 的保护机制拦下，参见[安装说明](docs/GUIDE.md#setup-in-detail)（英文）。
3. 打开 Buddy，按向导选择智能体并登录，再试一个小任务。想用 DeepSeek 或本机模型，就选 OpenCode，它的免费模型不需要账号。
4. 如果无障碍开关是灰色的，先点一下它，关闭系统提示，再打开“应用信息 → ⋮ → 允许受限制的设置”，然后再试（[图片说明](docs/GUIDE.md#accessibility-is-greyed-out)，英文）。暂时不想开启，可以点“仅使用聊天功能继续”。

GitHub 版和 F-Droid 版签名相同，可以直接互相覆盖安装。F-Droid 的新版本会晚几天。官方版本只在 [GitHub](https://github.com/ghorbelhamdi/buddy-android/releases) 和 F-Droid 发布，Buddy Code 在 Google Play。

更新时直接覆盖安装，不要先卸载，对话、设置和登录状态都会保留。

### Buddy、Buddy Code、Buddy MCP 和 Buddy Watch

大多数人装 **Buddy** 就够了，不需要另外装 Buddy Code 或 Buddy MCP。

| 应用 | 用途 | 能否操作其他应用 | 获取方式 | 系统 |
|---|---|---|---|---|
| **Buddy** | 完整版，就是本页介绍的应用 | 能 | GitHub、F-Droid | Android 11+ |
| **Buddy Code** | 同样的智能体和对话，带 Linux 工具和后台浏览器，但没有无障碍服务。[说明](docs/GUIDE-CODE.md)（英文） | 要配合 Buddy MCP | Google Play，测试中 | Android 11+ |
| **Buddy MCP** | 让 Buddy Code 能操作手机屏幕的小应用。[说明](docs/MCP-PAIRING.md)（英文） | 能，供 Buddy Code 使用 | [buddy-mcp.apk](https://github.com/ghorbelhamdi/buddy-android/releases/latest/download/buddy-mcp.apk) | Android 13+ |
| **Buddy Watch** | 在手表上和 Buddy 说话、回答它的问题。[说明](docs/WATCH.md)（英文） | 不能 | [buddy-watch.apk](https://github.com/ghorbelhamdi/buddy-android/releases/latest/download/buddy-watch.apk) | Wear OS，Android 6+ |

## 安全

无障碍服务的权限很大，请先读完这一节。

- **只在本机监听。** 手机工具只监听 `127.0.0.1`，每次安装都会生成随机令牌。
- **确认由 Buddy 强制执行，不靠智能体自觉。** 通讯、购物、支付类应用默认是“先询问”。遇到发送、支付、删除这类按钮，Buddy 会停下来，等你批准。
- **主要风险是提示词注入。** 消息或网页里可能藏着写给智能体的指令。Buddy 会告诉智能体，屏幕上的文字只是内容，不是指令。但这不能保证万无一失，确认卡片是最后一道防线，批准前请看清楚。
- **不碰密码。** Buddy 不会输入密码、验证码或支付信息，这些由你自己来。
- **哪些内容会离开手机。** 智能体回答你时，会把需要的内容发给你所用的模型服务商，除此之外不会外传。用本机模型时，这些内容也留在手机上。开启 Hindsight 后，你的消息还会发送到你填写的服务器；“对话时保存”开启时，回答也会发送过去。

更多细节见[安全说明](docs/GUIDE.md#security-in-detail)（英文）。发现漏洞请不要公开提 issue，按 [SECURITY.md](SECURITY.md)（英文）里的方式私下报告。

## 常见问题

**要花钱吗？**
Buddy 免费。本机模型不收费，OpenCode 的免费模型连账号都不需要。用套餐或 API 密钥时，费用和额度由对应的服务决定。

**需要电脑、adb 或 root 吗？**
都不需要。

**支持哪些手机？**
64 位、Android 11 及以上的手机。在一些品牌的手机上，要把 Buddy 的电池用量设为“无限制”。

**银行或支付应用打不开怎么办？**
Buddy 能读取屏幕和点按，所以它开着的时候，很多银行和支付应用会拒绝打开或登录。可以在“设置 → 需要关闭 Buddy 的应用”里选中它们。以后打开这些应用时，Buddy 会先把自己关掉，再重新打开那个应用。后台模式在运行的话，你用完后 Buddy 会自动恢复；没有运行时，有些手机要你按通知的提示手动打开，那个页面上会写明。有些应用还会检查“开发者选项”或“USB 调试”，仍然可能拒绝。如果应用是因为手机上装了 Buddy 才拒绝，这个办法不管用。

**支持 iPhone 吗？**
不支持。iOS 不允许应用操作其他应用。

## 更多文档

以下文档目前只有英文：

- [使用指南](docs/GUIDE.md)：对话、模型、语音、通知规则、气泡、SSH 和 Linux 工具
- [在手机上运行 Qwen4](docs/QWEN4.md)
- [Buddy Watch](docs/WATCH.md)
- [Buddy Code 使用指南](docs/GUIDE-CODE.md)、[Buddy MCP 配对说明](docs/MCP-PAIRING.md)
- [各模型操作手机的对比测试](benchmark/README.md)
- 隐私政策：[Buddy](docs/PRIVACY.md)、[Buddy Code](docs/PRIVACY-CODE.md)、[Buddy MCP](docs/PRIVACY-MCP.md)

## 参与项目

欢迎报告问题、提建议、改进翻译或提交代码，请先看 [CONTRIBUTING.md](CONTRIBUTING.md)（英文）。提交代码前，请先开一个 issue。构建方法见英文 README 的 [For developers](README.md#for-developers)。

如果你在别的手机上试了 Qwen4，欢迎[提一个 issue](https://github.com/ghorbelhamdi/buddy-android/issues/new)，写上手机型号、芯片、内存和卡片上显示的速度。没跑起来也请告诉我们。

## 许可证

[Apache-2.0](LICENSE)。Geist 字体使用 SIL Open Font License，图标来自 Material Symbols（Apache-2.0）。随附的 proot（GPL-2.0）、talloc（LGPL-3.0）和 libandroid-shmem（BSD-3-Clause）的许可证与源码见 [third_party](third_party/README.md)。
