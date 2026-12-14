# CrystalEngine 补丁和脚本使用指南

以下命令使用 PowerShell 7、Git 和 JDK 21。除首次克隆外，均从 CrystalEngine 根目录运行。遇到报错先停下，尤其要在提交、推送前检查暂存区。

## 先选对仓库

| 修改位置 | 提交方式 |
| --- | --- |
| 根目录的 `src/`、`android/`、`room/`、`scripts/`、`tests/`、文档和 `version.properties` | 在根仓库直接提交 |
| `work/` 中的 Mindustry 源码、Gradle 和 Android 配置 | 在 work 提交，再从根目录生成补丁 |
| `Arc/` 中的引擎源码和构建配置 | 在 Arc 提交，再从根目录生成补丁 |

根仓库的 `main` 推送到 R112007/CrystalEngine。两个子模块的 `origin` 分别指向 Anuken 的官方仓库，供升级时拉取。根仓库保存官方基准提交和补丁序列。日常开发不要把打过补丁的子模块 HEAD 暂存到根仓库，也无需推送到 Anuken。

## 首次克隆

~~~powershell
git clone https://github.com/R112007/CrystalEngine.git
Set-Location CrystalEngine
git submodule update --init --depth 1
./scripts/applyPatches.ps1
~~~

首次使用 Git 时先配置提交者姓名和邮箱，脚本会调用 `git am`。确认 Arc 和 work 都输出 `replay verified` 后，在 IDEA 关联 `work` 的 Gradle 构建。两个子模块使用 `ignore=all`，需分别检查状态。

~~~powershell
git status -sb
git -C work status -sb
git -C Arc status -sb
git ls-tree HEAD work Arc
~~~

最后一条命令显示当前固定的官方基准。子模块 HEAD 包含本地补丁时会与基准不同。已有开发目录不要重复执行首次初始化命令。

## 日常修改和推送

以修改 Android 包名为例，检查 `work/android/build.gradle` 的 namespace、applicationId 和 run 任务启动目标，三处保持一致。以下命令用于有新改动时。

~~~powershell
git -C work diff -- android/build.gradle
git -C work add -- android/build.gradle
git -C work commit -m "Update Android application ID"
./scripts/genPatches.ps1
git diff --cached --stat
git diff --cached -- patches/work
~~~

若改了 Arc，也要在生成前用 `git -C Arc` 提交。两个子模块都要干净，提交历史要保持线性。脚本按提交顺序导出补丁，在临时工作树重放并比较文件树，再替换和暂存补丁。新增提交可能改变前面补丁的邮件序号。

当前第 7 个 work 补丁引入独立 Android 包，第 8 个将包名改为 `io.r112007.crystalengine`。按顺序应用即可。纯中文提交标题可能生成 `0008-.patch` 这样的文件名，编号仍然有效。后续修改请从子模块源码开始，手改补丁会与提交历史脱节。

根目录同时改了文档或源码时，按实际路径另外执行 `git add -- 文件路径`。检查暂存区没有构建产物、密钥或临时文件，再提交推送。

~~~powershell
git diff --cached --name-status
git commit -m "Sync Android application ID patches"
git push -u origin main
~~~

只改根仓库文件时可跳过子模块提交和生成补丁。推送只会发送已经提交的内容。

## 脚本速查

| 脚本 | 用途 |
| --- | --- |
| `scripts/applyPatches.ps1` | 在官方基准上应用已保存的补丁，也可核对当前源码与补丁是否一致 |
| `scripts/genPatches.ps1` | 将两个子模块的本地提交导出到 `patches/work/` 和 `patches/Arc/` 并暂存 |
| `scripts/updateUpstream.ps1 v161` | 尝试升级到指定标签，重放补丁并暂存新基准、补丁和版本号 |
| `scripts/engine.ps1` | 以上三个入口共用的实现，日常使用入口脚本即可 |
| `scripts/checkServer.ps1` | 编译服务端类。加 `-Offline` 使用缓存的 Gradle、依赖和 `offline.gradle` |
| `scripts/setupWindowsPackr.ps1` | 下载并校验 Windows 打包工具和运行时，默认放在 `.gradle/packr/v4/` |
| `scripts/signAndroid.ps1` | 使用本机密钥签署已构建的 Android release APK 并校验签名 |
| `scripts/mirrors.gradle` | Gradle 同步时自动加载国内镜像。可用 `-PcrystalMirrors=false` 关闭镜像 |
| `tests/patches.ps1` | 用临时仓库验证升级、冲突保护和重试 |

## 签署 Android 正式版

从根目录运行以下命令，按提示在本地终端输入密码。脚本使用 Android SDK 中的 zipalign 和 apksigner，检查对齐后签名，验证通过后才替换 `work/deploy/CrystalEngine-release.apk`。

~~~powershell
./work/gradlew.bat -p work :android:assembleRelease
./scripts/signAndroid.ps1
~~~

默认密钥为 `$HOME/Downloads/crystalEngine.jks`，别名为 `crystalengine-alias`。可用 `-KeyStore`、`-Alias` 和 `-BuildTools` 覆盖路径、别名和 SDK 工具目录。脚本读取 `android-release-unsigned.apk`。如果已通过 Gradle 的 `RELEASE_*` 属性签名，直接使用 Gradle 输出的已签名 APK。请将密钥和密码保存在仓库之外。

## 升级 Anuken 版本

先按日常流程保存全部改动，确保根仓库和两个子模块干净。以下以 v161 为例，实际使用时替换为目标标签。

~~~powershell
./scripts/updateUpstream.ps1 v161
git diff --cached --submodule=short --ignore-submodules=none
./scripts/checkServer.ps1
~~~

脚本从两个官方仓库获取指定标签，按 Mindustry 的 `archash` 配对 Arc。成功后会保存本地备份分支、切换需要更新的子模块分支，并暂存基准指针、补丁和 `version.properties` 的 mindustryVersion。升级提交前不要再次生成补丁。完成下方构建和测试后提交。

~~~powershell
git commit -m "Update upstream to v161"
git push origin main
~~~

之后克隆该提交会使用已保存的基准。下次升级仍需明确指定新标签。单独修改 `mindustryVersion` 只会影响版本显示和构建号。不要直接在 work 或 Arc 执行 `git pull` 来升级。

## 升级遇到冲突

若日志指向 `upgrade/work` 或 `upgrade/Arc`，保留控制台给出的工作树路径和失败补丁的完整文件名。以下示例在根目录执行，按提示输入实际值。

~~~powershell
$tag = Read-Host '本次升级标签，例如 v161'
$module = Read-Host '子模块名 work 或 Arc'
$tree = Read-Host '日志中 upgrade 子目录下的冲突工作树完整路径'
$name = Read-Host '失败补丁文件名，包含编号和 .patch'
git -C $tree status
~~~

在该临时工作树中编辑冲突文件，确认冲突标记已清除。逐个暂存已解决的文件并继续。

~~~powershell
git -C $tree add -- (Read-Host '已解决的文件相对路径')
git -C $tree am --continue
~~~

只有继续成功后才导出修复。使用 Git 自己写文件可以保留邮件补丁编码。

~~~powershell
$dest = Join-Path $PWD ".codex-temp/resolutions/$tag/$module"
New-Item -ItemType Directory -Force $dest | Out-Null
$patch = git -C $tree format-patch -1 --binary --full-index -o $dest
if ($LASTEXITCODE) { throw '导出修复失败' }
if ((Split-Path $patch -Leaf) -cne $name) { Rename-Item -LiteralPath $patch -NewName $name }
./scripts/updateUpstream.ps1 $tag
~~~

后续补丁若冲突，使用新日志中的工作树重复处理。成功后移走该标签的临时修复，避免下次重试时误用。若报错位于 `check` 阶段，先核对本地提交与已保存补丁是否一致。若报错涉及磁盘或切换分支，先检查三个仓库的状态和 `backup/` 分支。不要把 `.codex-temp/` 提交到 Git。

## 构建与验证

Windows 首次打包先运行 `./scripts/setupWindowsPackr.ps1`。若设置了 `JDK_DIR`，该目录需包含 `packr.jar` 和 `jre-windows64`。Android 需配置 `ANDROID_HOME` 或在 `work/local.properties` 中填写 `sdk.dir`，然后重新加载 Gradle。

~~~powershell
./work/gradlew.bat -p work :desktop:packrWindows64
./work/gradlew.bat -p work :android:assembleDebug
./work/gradlew.bat -p work :server:dist
./tests/import.ps1
./tests/room.ps1
~~~

Windows 发行目录和 ZIP 位于 `work/deploy/`，分发时保留完整运行时。调试 APK 位于 `work/android/build/outputs/apk/debug/`。服务端 JAR 位于 `work/server/build/libs/`，后两个测试依赖该构建。补丁重放只验证源码一致性，升级后还应启动游戏检查实际联机和存档兼容性。
