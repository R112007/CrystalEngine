# CrystalEngine

这是独立的 Mindustry 引擎补丁仓库。根仓库记录官方基准提交、补丁和新增源码。首个补丁把根目录 src 下的 Java 源码加入 core。桌面版、Android 13 及以上版本和独立服务器支持多地图房间。

## Android 安装与原版数据迁移

Android 应用名为 CrystalEngine，包名为 `io.r112007.crystalengine`，可与原版 `io.anuke.mindustry` 共存。默认数据目录为 `/storage/emulated/0/Android/data/io.r112007.crystalengine/files/`。桌面版路径不变。

1. 在原版「设置 → 数据 → 导出数据」保存 ZIP 到下载目录。只导入自己信任的备份，模组可以执行代码。
2. 在 CrystalEngine 主菜单打开「设置 → 数据 → 导入数据（含原版）」，确认后选择 ZIP，无需解压。
3. 导入完成后游戏退出，重新打开即可。两个应用的数据彼此独立，之后不会自动同步。

导入会校验压缩包和设置文件，并将本应用原有的设置、地图、存档（含战役）、模组、蓝图、资源缓存和预览移入数据目录下的 `import-backups/import-<随机标识>/`。这些内容将整体替换，ZIP 中缺少的目录也只保留旧备份。请为 ZIP 副本和解压内容留足空间。若需恢复，请先关闭游戏，将对应备份中的文件和目录还原到数据目录。

新包已有的 `rooms/` 不受导入影响。原版导出格式不包含多地图房间。若之前使用原版包名的旧版引擎，请在卸载前单独备份并迁移 `rooms/`。

## 多地图联机

1. 房主进入游戏，打开「创建联机游戏」，填好玩家名和端口，点击「创建」直接开房。尚未存档的地图会先创建本地存档，已有房间沿用上次配置。游戏内托管、PvP 自动开房和模组调用 `net.host` 都使用多地图房间。连接外部服务器时，能否切图取决于该服务器是否支持多地图。
2. 需要增加地图时，开房前点「创建」右侧的齿轮。「当前地图」关联正在玩的进度，「选择存档」关联房主已有的本地存档，「导入 msav」可多选外部文件。也可提前把文件放入房间目录。支持中文、空格和大小写扩展名。
3. 勾选同时运行的地图，点「设为入口」指定出生地图，点「保存配置」返回，再点「创建」。取消勾选只会停用该图。每张图都要有默认队伍核心、兼容的存档版本和内容模组。存档继承规则和进度，编辑器地图按生存模式启动。加载失败时查看房间目录的 `room.log`。
4. 玩家进入房间后直接留在入口地图。各地图可以自行提供前往其他地图的按钮。聊天框输入 `/world` 可手动打开列表，也可用 `/world 峡谷 测试` 或 `/world #2` 切图。纯数字优先按文件名匹配，再按菜单编号匹配。
5. 房间每分钟和正常关房时直接保存到房主的 `saves/`。房主退出后，请等保存完成再关闭游戏。加入者的本地存档不参与同步。

### 房间数据与命令

房间配置位于游戏数据目录的 `rooms/<存档标识>/`，地图 ID 与本地存档文件名的对应关系保存在 `links/`。外部地图首次导入时会分配本地存档位，外部原文件保持不变。战役区块对应房主同一区块的存档，同一个存档只能启用一次。

旧房间已有对应本地存档时，以房主本地存档为准，旧的 `data/<ID>/world.msav` 保留在原处。尚未关联本地存档的旧地图可在首次开房时迁入 `saves/`。独立服务器仍使用自己的房间目录保存地图。

`selection.txt` 第一行指定入口，其余各行列出停用的 ID。无配置时旧房间优先进入 main，其余按文件名排序。

- 普通聊天局限于当前地图。`/g 消息` 向整个房间发送消息。
- 房主可对本图在线玩家执行 `/roomadmin grant 玩家名` 或 `/roomadmin revoke 玩家名`。管理员变更和 UUID、IP 封禁事件会同步到运行中的其他地图。
- 管理员在默认队伍时可执行 `/ship 3 copper 100`，从本图核心向菜单第 3 张图的默认队伍核心运送 100 铜。库存不足或目标容量不足时不会完成运输。正常关房会等待运输处理完毕，各图独立存盘，异常断电时无法保证跨文件原子性。
- 战役房间在开房和正常关房时同步房主的科技、部分投入及历史占领记录。已解锁科技优先，同一研究的每种材料取已投入的较大值，避免重复计入。房间记录保存在 `data/campaign.txt`。科技树沿用原版显示，材料栏显示当前地图的核心库存。
- 房主和加入者都可从「暂停 → 行星地图」查看区块。行星地图按房间的基地和科技进度显示区块，隐藏尚未满足前置条件的远端区块。手机和桌面客户端可在房间列表到达前打开当前行星，收到列表后界面会自动刷新。
- 打开行星地图时会从房主获取基地名称、图标、波次、库存和物流等统计。区块详情沿用单人界面，可查看统计、前往基地和发射。联机时禁用改名、换图标和放弃区块，加入者的本地存档保持不变。
- 联机战役沿用当前暂停菜单、行星地图和科技树。使用 Crystal 时请同时更新引擎和模组。成功切图时不广播断线和重新加入消息，实际退出仍会提示。
- 替换界面的模组可通过 `mindustry.core.RoomClient` 查询区块和研究权限，调用 `travel` 和 `research` 提交请求，监听 `RoomClient.Changed` 刷新数据。`mindustry.ui.RoomCampaignUI` 提供可选的区块显示和发射流程。自行用 `net.client()` 拒绝客户端的界面仍需适配。
- 当前基地脱离战斗后，房主和加入者都能向符合条件的同星球区块发射。服务器从当前地图的共享核心扣除建造和携带的物资，只移动发起人。联机发射支持原版标准核心蓝图，暂不支持自定义蓝图。
- 选择房主已有的基地可直接前往，尚未运行的基地会按需加载，不扣发射费用。房间配置中已禁用的区块不可进入。普通地图可使用自定义按钮或 `/world` 切换已运行的地图。
- 战役图中，只有房主能在科技树中点击研究，移动端点选节点后再点「研究」。加入者（包括管理员）只能查看进度。房主也可输入 `/research conveyor` 研究传送带，参数使用内容内部名。服务器检查当前星球、前置条件和核心库存，每次按各材料的剩余需求扣除当前地图可用库存，凑齐后同步解锁。未完成的投入保存在房间的 `data/campaign.txt`，同一星球可跨图继续研究。各图库存和波次独立，未加载的区块不模拟。
- 默认所有地图全速运行。可在房间目录新建 UTF-8 的 idle.properties，写入 `*=slow` 让无人地图每秒约更新十次，另起一行写 `basin=sleep` 暂停指定无人地图，或 `basin=active` 保持全速。地图仍驻留内存。
- 服务端模组在模拟线程调用 `crystalengine.RoomTravel.destinations()` 获取 ID 列表，用 `RoomTravel.move(player, id)` 请求切换。返回 true 代表已提交，目标地图仍会检查登录条件。

桌面房主启动独立 Java 进程，每张地图加载独立游戏和模组实例。地图越多，内存和处理器开销越大。桌面托管加载已启用的非隐藏模组，加入者需匹配游戏版本和内容模组。仅使用可信且支持无头服务器的模组。直连使用同一端口的 TCP、UDP，已验证官方 v160.8 桌面客户端加入和独立切图。

Android 房主需要 Android 13（API 33）或更高版本。开房时自动加载已启用的非隐藏模组，包括未声明 `hidden` 的模组。Java 模组需要包含 `classes.dex`，并能在无头服务器运行。加入者需启用相同版本的内容模组。隐藏模组不会自动加载到房间服务。每张地图独立初始化模组，同一个模组只缓存一份只读代码包，关房时清理。

Android 房间启动时会检查房主选用的模组能否加载，并按内部名检查存档记录的模组是否齐全。更换模组版本前请备份房间存档。已在 API 37 模拟器内用 Crystal 1.1.3 验证双地图启动、双客户端切图、保存和重新载入。尚未验证实体手机和完整的图形界面操作。

桌面发行包和 Android 客户端首次启动时从包内安装官方 CLaJ 2.4.5，无需访问 GitHub。已有版本、禁用状态和已有自定义列表会保留。安装后卸载不会自动重装，清除游戏设置会重置安装标记。新安装且没有自定义列表时，会把该版本的 8 个公共中继写入自定义服务器，在线列表超时也可手动选择。中继可用性随网络变化。独立服务器跳过安装。作者署名、许可和对应源码地址见 defaults/claj/NOTICE.txt 和 LICENSE.txt，发布时请在下载处同时提供对应源码。

启用 CLaJ 模组后，房主先点「创建」，进入游戏后在暂停菜单打开 CLaJ 房间管理，创建邀请链接。加入者用 CLaJ 打开链接即可和直连玩家进入同一房间。桌面房主也可以提前在齿轮配置中保存中继地址 `host:port`，由房间自动创建邀请。已在桌面端用 CLaJ 2.4.5 和本地中继验证独立切图。本次自动安装测试使用本地中继，Android 实机尚未验证。当前托管不创建 Steam 大厅。

### 独立服务器与验证

在独立房间目录放入一个或多个 .msav，使用实际 JAR 绝对路径执行下方命令。输入 `stop` 保存退出。独立服务器在所有玩家离线后继续运行。

~~~powershell
java -cp "D:\CrystalEngine\work\server\build\libs\server-release.jar" crystalengine.RoomServer . 6567
~~~

在引擎根目录运行以下命令。room.ps1 验证三客户端、聊天、战役历史合并、研究扣费、运输、备份恢复和桌面房主退出。desktop-room.ps1 启动两个真实 SDL 游戏实例，在 .codex-temp 下保存截图和日志。可附加 `-GuestJar <官方桌面版路径>` 指定加入端。

~~~powershell
./work/gradlew.bat -p work :server:dist :desktop:dist :android:assembleDebug
./tests/room.ps1
./tests/desktop-room.ps1
./tests/desktop-room.ps1 -Campaign
./tests/desktop-room.ps1 -Launch
./tests/desktop-room.ps1 -HostLaunch
./tests/desktop-room.ps1 -Standby
~~~

使用 PowerShell 7 和 JDK 21 执行 `./tests/claj-room.ps1 -ClajSource D:\src\claj`，参数指向 CLaJ 2.4.5 源码目录（已测提交 `c5bc107`）。脚本编译并启动本地中继和房间，默认端口分别为 17794 和 17795，结束时清理测试进程和临时目录。加上 `-BundledClaj` 测试两份空白客户端自动安装，或加上 `-ClajJar "$env:APPDATA/Mindustry/mods/claj-client.jar"` 可用两台桌面客户端通过该中继测试战役切图和重新开房。

## 目录与版本

[补丁和脚本使用指南](docs/patches.md) 提供首次克隆、日常提交、更新上游、解决冲突、构建和推送的操作示例。

- work 为 Anuken/Mindustry，初始版本 v160.8。Arc 取自 Anuken/Arc，按 Mindustry 的 gradle.properties 中 archash 配对。
- patches/work 和 patches/Arc 保存按文件名排序的 Git 邮件补丁。每个功能尽量使用独立的线性提交。
- src/crystalengine 放新增 Java 代码。这里的改动直接在根仓库提交。
- .codex-temp 存放验证工作树、旧补丁和冲突现场，不进入版本控制。

在仓库根目录使用 PowerShell 7 和 Git。当前机器已经初始化。只有全新克隆主仓库后才需要执行以下两步。

~~~powershell
git submodule update --init --depth 1
./scripts/applyPatches.ps1
~~~

子模块的 ignore=all 用于防止日常 git add 意外把打过补丁的提交写为上游版本。根仓库状态不会列出子模块内的改动。分别用 git -C work status 和 git -C Arc status 检查。不要在开发中的子模块直接 pull 或 update。

## 日常开发

在 work 或 Arc 里修改并提交源码。若首次克隆后处于 detached HEAD，可以先在相应子模块用 git switch -c 创建开发分支。然后从根目录执行以下命令。

~~~powershell
./scripts/genPatches.ps1
git diff --cached
git commit -m "Refresh engine patches"
~~~

生成脚本要求子模块干净，并在临时工作树重放补丁，比较 Git 树对象后才替换旧补丁。请勿提交构建生成的无关文件。如果仅有换行符差异，先用 git diff 检查。

## 更新官方版本

先保存所有开发提交和补丁。下面用初始标签演示参数格式，升级时换成目标版本。

~~~powershell
./scripts/updateUpstream.ps1 v160.8
git diff --cached --submodule=short
./scripts/checkServer.ps1
~~~

脚本从两个官方仓库获取同名标签，在 Arc 的本地对象和标签最近 60 个提交中解析 archash。若解析失败，先在 Arc 获取包含所需提交的更完整历史。两个子模块均验证通过后，脚本创建本地 backup/时间戳 分支，切换到新分支并暂存基准和补丁。检查编译和联机后，在根仓库提交升级。脚本不推送远程。暂存的升级提交前不要再次运行升级或生成脚本。

本机已缓存 Gradle 和依赖时可执行 ./scripts/checkServer.ps1 -Offline。该选项只使用缓存，通过 offline.gradle 识别已缓存的镜像依赖。测试脚本 ./tests/patches.ps1 在临时本地仓库验证升级、冲突保护和重试。

## 升级冲突

控制台会输出失败工作树和补丁文件名。原开发目录保持不变。进入输出的 upgrade/work 或 upgrade/Arc 目录，解决冲突后执行 git add 和 git am --continue。通过 git format-patch -1 -o 导出修复的提交，放入根目录下 .codex-temp/resolutions/目标标签/子模块名/，文件名必须与失败补丁完全一致，包括序号。回根目录重新执行相同升级命令。修复文件只在升级对应标签时使用，成功后应移出该目录。

重放完成只能确认源码一致性，不能证明网络协议或游戏行为兼容。切换分支和写入文件并非原子操作。遇到磁盘或权限错误时应先检查三个仓库的状态及 backup 分支。

## 国内依赖镜像

scripts/mirrors.gradle 由 Arc 和 work 的 settings.gradle 补丁加载，适用于 IDEA 同步和 Gradle 命令行。普通依赖优先使用阿里云公共仓库和华为云 Maven 镜像，保留上游仓库。命令行传入 -PcrystalMirrors=false 可关闭该脚本的镜像。Gradle Wrapper 发行包下载地址保持原样。

org.lwjgl 组的 3.4.2-SNAPSHOT 元数据已失效，单独映射为 3.4.2 正式版。这条规则独立于镜像开关，其他版本沿用上游声明。更新时使用 scripts/updateUpstream.ps1，避免直接在子模块中 pull。若上游改动 settings.gradle 导致补丁冲突，按上文流程处理。IDEA 只关联 work 和 Arc 两个构建。

## Android 与 Windows 构建

IDEA 关联 work 后，Gradle 会在检测到 ANDROID_HOME 或 work/local.properties 中的 sdk.dir 时包含 :android。只设置 ANDROID_SDK_ROOT 时，请在 work/local.properties 中写入 sdk.dir=C:/路径/到/SDK，使用正斜杠。SDK 需包含 platforms/android-36、build-tools/36.0.0 和 platform-tools。配置后重新同步 work，用 :android:compileDebugJavaWithJavac 验证。local.properties 仅保存在本机。如果使用项目内的 .gradle/android-sdk，请保留该目录或在清理后重新配置 SDK。

首次构建 Windows 发行包时，在 CrystalEngine 根目录运行 ./scripts/setupWindowsPackr.ps1。脚本下载并校验 Anuken/MindustryJreBuilds v4 的 packr.jar 与 Windows 运行时，存放在 .gradle/packr/v4。之后运行 work 的 :desktop:packrWindows64，输出位于 work/deploy。若已设置 JDK_DIR，优先使用该目录下的 packr.jar 和 jre-windows64。这里的 JDK_DIR 与运行 Gradle 的 JAVA_HOME 用途不同。

## 统一版本配置

根目录的 version.properties 管理三个字段。mindustryVersion 是上游构建号，写作 160.8，不带 v。engineName 和 engineVersion 分别表示引擎名称和独立版本，修改后重新构建即可生效。客户端菜单、Android versionName 和服务端 version 命令会显示引擎信息。联机仍使用 Mindustry 的数字构建号和原有版本类型。Android versionCode 继续沿用上游逻辑。

scripts/updateUpstream.ps1 在补丁重放验证通过并更新子模块后，只替换 mindustryVersion，随同补丁和子模块指针暂存。提交前可用 git diff --cached 检查。临时构建可传入 -Pbuildversion=160.8 覆盖构建号。work/core/assets/version.properties 由 Gradle 自动生成，手动修改会在下次构建时被覆盖。
