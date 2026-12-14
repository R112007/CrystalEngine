# CrystalEngine

这是独立的 Mindustry 引擎补丁仓库。根仓库记录官方基准提交、补丁和新增源码。首个补丁把根目录 src 下的 Java 源码加入 core。桌面版和独立服务器支持多地图房间。

## 多地图联机

1. 桌面版进入战役区块或普通地图，打开联机托管界面，选择「多地图联机」。普通托管按钮仍按原版方式工作。
2. 首次创建时将当前地图复制成 main。房间自带 station 空间站，首次创建前可在「打开房间目录」中放入 station.msav 替换默认空间站。
3. 需要更多地图时，关房后把地图或存档放在房间目录，再重新开房。例如 underground.msav 会增加 underground 选项。名称限 1 至 32 个小写英文字母、数字、短横线或下划线。地图需要默认队伍核心，普通地图按生存规则加载。
4. 玩家通过同一个服务器地址和端口加入，初始进入 main。聊天栏输入 `/world` 打开选图菜单，也可用 `/world station`、`/world main` 或 `/world underground`。切换只影响本人。各地图的时间、单位、库存、聊天和管理记录独立，无人时也会运行。
5. 桌面房主断开后房间会保存并关闭。再次从同一存档打开「继续房间」即可。房间不向单人存档回写，战役只接续当前区块，没有跨区块运输或全星球模拟。

房间位于游戏数据目录的 `rooms/<存档标识>/`，未存档地图按地图名称生成标识。每分钟和正常关房时写入 `data/<地图名>/world.msav`。已有进度优先于同名初始文件。请保留初始文件，额外地图依靠它们注册。重置某张地图前先关房，备份并移走对应的 data 子目录。开房出错时查看房间的 room.log。

桌面房主会启动单独的 Java 进程，每张地图加载独立的游戏和模组实例。地图越多，内存和处理器开销越大。桌面托管加载已启用的非隐藏模组，加入者需匹配游戏版本和内容模组。仅使用可信且支持无头服务器的模组。Android 可作为加入端。直连使用原版协议和同一端口的 TCP、UDP。像素联机尚未验证。CLaJ 的创建房间功能依赖房主进程内的服务器，当前多地图模式无法直接使用该功能。

### 独立服务器与验证

在单独的房间目录准备 main.msav 和可选的其他地图。将下方 JAR 路径换成实际绝对路径，启动后输入 `stop` 保存退出。独立服务器在所有玩家离线后继续运行。

~~~powershell
java -cp "D:\CrystalEngine\work\server\build\libs\server-release.jar" crystalengine.RoomServer . 6567
~~~

在引擎根目录运行以下命令可验证三张地图联机、菜单选择、战役存档恢复和桌面房主退出。测试使用 ArcNet 协议客户端，临时数据位于 .codex-temp。

~~~powershell
./work/gradlew.bat -p work :server:dist :desktop:dist :android:compileDebugJavaWithJavac
./tests/room.ps1
~~~

## 目录与版本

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
