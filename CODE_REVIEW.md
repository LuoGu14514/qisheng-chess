# qisheng-chess 代码与设计审查报告

- 审查日期：2026-12-25
- 审查对象：`D:/代码/qisheng-chess`，master @ `3023746` + 当前工作区未提交改动（含 v0.4.22 Architectury 移除）
- 范围：68 个主源文件（约 12743 行）+ 13 个测试 + `common/src/main/resources/` 全部资源
- 方法：按「PVP 状态机 / 引擎规则 / 网络命令 / 客户端 GUI」四模块并行通读，再对全部 CRITICAL 逐条交叉复核源码

---

## 一、总体结论

这是一个**架构设计成熟、业务校验扎实、文档质量高**的模组：`BoardVariant` 抽象统一了 5 个棋种，`GameLogic` 作为纯规则入口被 CLI / C2S / GUI 三条路径共用，`ChineseChessEngine` 门面隔离了 xqwlight C 移植的脆弱性，客户端防御性编程与缓存设计到位，153 个单元测试通过。

但存在 **9 项 CRITICAL** 与约 **26 项 WARN**，集中在三类系统性缺口：

1. **并发线程模型（最严重）**：全部 C2S 处理器在 Netty 网络线程直接修改对局与世界，未切回主线程，使整个服务端状态机暴露于双线程竞态。
2. **多变种扩展遗留的「象棋中心」假设**：v0.3/v0.4 扩展国际象棋/五子棋/围棋时，多处仍按中国象棋单变种编写，在异种路径上集中爆发为 NPE、状态损坏、规则错误与 GUI 错位。
3. **C→Java 移植与规则完整性**：xqwlight 移植存在值/引用语义错误，长将判负、自然限着等规则被过度简化。

> 严重度定义：**CRITICAL** = 崩溃 / 存档损坏 / 对局结果错误 / 越权；**WARN** = 边界缺陷或健壮性/一致性问题；**INFO** = 可维护性改进。

---

## 二、CRITICAL 问题

### C1. 全部 C2S 处理器在 Netty 网络线程直接改世界与会话，未 `server.execute`
- **位置**：`fabric/.../FabricServerNetworkBridge.java:65-74, 127-142`
- **复核**：`C2SHandler.receive` 仅 `body.accept(buf, player)`，无任何线程调度；`registerGlobalReceiver(ResourceLocation, PlayChannelHandler)` 的 handler 按 Fabric API 契约运行在网络线程（同文件 S2C 侧则全部用了 `mc.execute`）。
- **触发**：任意客户端发送 7 个 C2S channel（落子、认输、求和、换边、聊天）。
- **影响**：网络线程并发访问 `SessionManager` / `GameSession` 的非线程安全字段、`HashSet<UUID> spectators`、引擎棋盘、`level.getBlockState` / `be.setChanged()`，与主线程 tick（PVC 回写、断线、命令、自动存档）竞争 → 数据竞争、可见性问题、`ConcurrentModificationException`、存档损坏。
- **根因**：把「handler 运行在主线程」当作未明说的前提；`ConcurrentHashMap` 只保护 map 本身，保护不了 `GameSession` 内部状态。
- **修复方向**：网络线程先把 `buf` 解码为不可变数据对象（注意 `buf` 在 handler 返回后释放，不可直接闭包，需 `retain()`/`release()`），再 `server.execute(() -> ...)` 在主线程执行全部世界/会话读写；或改用 `registerGlobalReceiver(PacketType, PlayPacketHandler)`（Fabric 内部自动切主线程）。

### C2. 非象棋对局玩家断线必然 NPE，并造成状态/存档损坏
- **位置**：`common/.../event/PlayerDisconnectHandler.java:114-143`（核心 `:123`）
- **复核**：`session.getChessData().fromFen(CChessUtil.INIT)`；`GameSession.getChessData()` 对非 `Position` 返回 `null`（`:154-156`），`CChessUtil.INIT` 是象棋 FEN。
- **触发**：国际象棋 / 五子棋 / 9路·19路围棋任意对局中玩家断线。
- **影响**：第 117-122 行已把会话改为 `WAITING`、清空座位后才抛 NPE，导致第 125-129 行 `evictPlayer` 与第 141-142 行最终广播未执行 → 棋盘 WAITING 却保留终局盘面，`playerInGame` 残留 UUID 阻挡存活者加入其他棋盘，自动保存写入不一致状态。其他复位路径（`AbstractChessBoardBlock:287`、`ModCommands:214`）均正确使用 `variant.initialState()`。
- **修复方向**：改用 `session.setBoardState(session.getVariant().initialState())` 并复位 `lastMove*`；用 `try/finally` 保证 `evictPlayer` 与广播必达。

### C3. 非象棋对局经 C2S 加入即 NPE
- **位置**：`common/.../pvp/BoardMessages.java:23-27`；调用点 `ChessInteractC2SPacket.java:170, 173, 183`
- **复核**：`CChessUtil.boardToAscii(session.getChessData())`，`boardToAscii` 内 `:65` 直接 `p.squares[sq]`，无判空；`ModCommands.java:242-249` 已显式 `if (xiangqiPos != null)` 保护，证明此处是遗漏。
- **触发**：五子棋/围棋/国际象棋中第二名玩家 `ACTION_JOIN`、PVC 首位玩家加入或旁观者加入。
- **影响**：NPE 发生在 `joinGame` 已置 `PLAYING` 并写入双方 UUID 之后、`broadcastSync` 之前 → 客户端收不到同步、区块未标脏、重启丢局。
- **修复方向**：`BoardMessages.sendTo` 内判 `Position p = session.getChessData(); if (p != null)`，其余变种打印变体 FEN 或跳过 ASCII。

### C4. 中国象棋「六十回合自然限着」被实现成三十回合
- **位置**：`common/.../util/CChessUtil.java:106-108`（调用 `GameSession.java:278-281`）
- **复核**：`return position.moveNum > 60;`；`Position.makeMove` 每走一步 `moveNum++`（`:562, :579`），`setIrrev` 置 1（`:495`），即 `moveNum` 是**半回合数（ply）**。
- **影响**：双方仅 60 个半回合（30 个完整回合）无吃子即被错误判和，比官方规则提前一半终局，直接写入 `GameResult.DRAW`。
- **修复方向**：改为 `position.moveNum > 120`（60 回合 = 120 半回合），或明确命名为「120 步无吃子」并同步注释与测试。

### C5. 中国象棋长将被误判为和棋
- **位置**：`common/.../util/CChessUtil.java:111-113`（调用 `GameSession.java:279`）
- **复核**：`isRepeat` 仅 `position.repStatus(3) > 0`，丢弃了 `repStatus` 返回位中的长将标志（bit1 本方长将、bit2 对方长将，`Position.java:1044-1066`）；`repValue`/`banValue` 本已实现长将方判负语义，上层未用。
- **影响**：本应判长将方负的对局被判和棋，直接改变结果。
- **修复方向**：在 `GameSession.checkGameOver()` 的 Xiangqi 分支依据 `repStatus(3)` 位标志区分「长将判负」与「三次重复判和」，由 variant 暴露 `isPerpetualCheckLoss(state)`。

### C6. `Search.probeHash` 原地篡改置换表将杀分值（C→Java 值/引用语义移植错误）
- **位置**：`common/.../engine/xqwlight/Search.java:101-133`（关键 `:113, :119`）
- **复核**：`HashItem hash = getHashItem()` 返回的是 `hashTable[]` 中的**对象引用**，随后直接 `hash.vl -= (short) pos.distance` / `+=`，永久改写置换表项；原版 C 是结构体值拷贝。
- **影响**：将杀分值在多次迭代/节点反复命中同一项时逐次失真，可能把杀棋分降到 `WIN_VALUE` 以下、把败势误读成优势，导致 AI 漏杀、错杀或劣着；`short` 反复运算有溢出风险。
- **修复方向**：引入局部 `int vl = hash.vl;`，所有 `± distance` 只作用于局部变量，禁止在 `probeHash` 中写 `hash.vl`。

### C7. 国际象棋 GUI 复用「交叉点」坐标系，棋子/高亮/落点错位半格且末行末列溢出边框
- **位置**：`common/.../client/CChessBoardScreen.java:885-945, 536-537, 1510-1522`
- **复核**：`boardW = (cols-1)*cell`、`squareX(c)=boardX+c*cell` 属象棋/五子棋/围棋「线交点」体系；国际象棋方格 `fill(x,y,x+cell,y+cell)` 把交叉点当左上角，而棋子/高亮中心 `viewCX=squareX(viewFile)` 也落在左上角，且最后一行/列超出 `drawFrame` 的 `boardW+16`。
- **影响**：8×8 棋盘棋子跨压相邻格、坐标标签与棋子不对应、右下角溢出木框，对弈难以辨认棋位；黑方翻转视角进一步错位。
- **修复方向**：为方格类棋种引入独立几何（`cellCenterX(c)=boardX+c*cell+cell/2`、`boardW=cols*cell`），统一方格/棋子/边框/标签/高亮；翻转时标签随 `viewFile/viewRank` 镜像。

### C8. 国际象棋选子高亮误用象棋 256 坐标解码，几乎完全不显示
- **位置**：`common/.../client/CChessBoardScreen.java:942` → `:1344-1352`
- **复核**：`drawSelection` 硬编码 `sf=(sq&0xF)-3, sr=((sq>>4)&0xF)-3`（依赖 `Position.FILE_LEFT/RANK_TOP=3`），而国际象棋 `sq=file+rank*8`（0..63）。
- **影响**：`sq>>4 ≤ 3` 使 `sr ∈ [-3,0]`，绝大多数情况直接 `return`，黄色选中框消失；仅 `sq≥48` 才可能绘制且列映射错误。
- **修复方向**：`drawSelection` 改为接收 `BoardVariant`，用 `v.isValidSquare(sq)` + `v.fileOf/rankOf` 解码（参照已正确实现的 `drawLastMoveSquare:1371`），并统一使用 C7 的方格中心坐标。

### C9. `/qisheng reset` 无权限校验，任意旁观者可重置并踢出双方
- **位置**：`common/.../command/ModCommands.java:77-78, 189-228`（核心 `:193-220`）
- **复核**：注册树无 `.requires`，`doReset` 全程无 `hasPermission`；`:193` 注释「否则(旁观者/管理员)需要权限」未实现；且 `:214-220` 漏清 `lastMove*`。
- **影响**：任意玩家旁观某局后执行 `/qisheng reset` 即可强制踢出红黑双方、清空对局；等同对任意对局的拒绝服务。
- **修复方向**：非对局参与者或重置 PLAYING 对局必须 `hasPermission(OP_LEVEL)`；所有复位路径统一调用 `resetFinishedBoard`（含 `lastMove*` 清理）。

---

## 三、WARN 问题（按模块）

### PVP 状态机与持久化
| 编号 | 位置 | 问题 | 触发 / 影响 | 修复方向 |
|---|---|---|---|---|
| W1 | `GameSession.java:327-364` | `fromTag` 在 `Variant`/`FEN` 损坏时留类型错配的 `boardState` | `parseState` 返回 null 时 `boardState` 仍是默认象棋 `Position`，`variantId` 与状态不匹配的僵尸会话，规则调用恒 false 卡死；`save()` 静默覆盖存档 | `parsed==null` 时置 `v.initialState()` 并降级 `WAITING`+清座位；未知 `savedVariant` 回落 `DEFAULT_ID` |
| W2 | `GameSession.java:302-316,327-364` | 和棋计数器与重复历史不持久化 | NBT 只存 2 字段 FEN；xqwlight `moveNum/distance/mvList/keyList` 与 `IntChessBoard.positionHistory` 不入库，重启后限着/三次重复判和失效，玩家可借重启规避必和 | NBT 增加不可逆步数/历史计数，`fromTag` 后重建引擎历史 |
| W3 | `AbstractChessBoardBlock.java:200-231,264-271`、`ChessInteractC2SPacket.java:147-178` | 首位玩家加入 WAITING 未标脏区块 | `markChanged` 只挂 `broadcastSync`，首次坐下/变体改写不广播同步 → 自动保存时座位与变体丢失 | 所有改变持久化字段的路径显式 `markChanged` |
| W4 | `PvcController.java:98-101,111-117,125-157`、`QishengChess.java:45-47` | `IN_FLIGHT` 检查-写入非原子，静态状态不随 `resetAll` 清理 | 并发 `maybeSchedule` 可留下无对应任务的标记使电脑 30s 不应手；集成服切换/重启残留旧 `MinecraftServer` 回包与标记 | `IN_FLIGHT.compute(...)` 原子操作；`resetAll` 清理并处理 `WORKER` 生命周期 |
| W5 | `GameSession.java:61,206-209`、`SessionManager.java:81-90` | `getSpectators()` 直接暴露内部 `HashSet` | 无并发保护，外部可绕过索引改名单，与写操作并发抛 `ConcurrentModificationException` 或产生幽灵旁观者 | 改 `ConcurrentHashMap.newKeySet()`，`getSpectators()` 返回 `Set.copyOf` |
| W6 | `CChessTileEntity.java:67-100`、`GameSession.java:127-133` | `ensureSession` 无条件 `setVariantId` 摧毁进行中盘面且不复位 `sdPlayer` | 变体不一致时清空盘面但座位/回合仍在，输入回合检查与引擎侧走子方错位 | 仅 WAITING 且双座空时允许改 variant，否则整局复位并广播 |
| W7 | `AbstractChessBoardBlock.java:151-162`、`SessionManager.java:80-90,119-124` | 会话仅方块破坏时移除，离线玩家索引滞留 | `sealedIndex` 把离线 UUID 永久写入 `playerInGame`，重启后阻挡其加入任何棋盘 | 增加区块/维度卸载回收；`adopt` 仅对在线玩家建索引 |
| W8 | `GameBroadcaster.java:55-63,72-80,232-246` | `sendToAll` 只遍历本维度 `level.players()` | 对局中一方传送到其他维度后收不到同步且座位仍占用，他人无法接管 | 遍历 `server.getPlayerList().getPlayers()` 并按 `isRecipient` 过滤，或跨维度自动判负/清座 |
| W9 | `GameSession.java:349`、`GameLogic.java:167,223,250,278,318` | `session.sdPlayer` 与 `boardState.sdPlayer` 双份走子方状态可能不同步 | 手改存档冲突、W6、Go 双虚手终局时 `applyPass` 不翻 `b.sdPlayer` 而 `tryPass` 翻 `session.sdPlayer` → 要求错误方走子或错判胜者 | 以 `v.sideToMove(boardState)` 为唯一真相 |

### 引擎与规则
| 编号 | 位置 | 问题 | 触发 / 影响 | 修复方向 |
|---|---|---|---|---|
| W10 | `InternationalChessVariant.java:614-649` | `wouldExposeKing` 吃过路兵分支条件不足 | 缺 `df!=0` 与 `b.squares[dst]==0`，`loadFen` 不校验 en-passant 一致性时只读 `canMove` 会覆盖己方兵格，破坏棋盘 | 与 `makeMove` 一致补条件，并在 `loadFen` 校验 |
| W11 | `InternationalChessVariant.java:178,226,248,577-596` | 走法生成缓冲固定 128，理论最大合法着法 218 | 多子开放局面 >128 合法着法抛 `ArrayIndexOutOfBoundsException` | 改 `new int[256]` 并在写前判容量 |
| W12 | `engine/xiangqi/XiangqiVariant.java:141-159` | `pieceFenChar` 棋子编码整体错位一位且漏「兵」 | `pc&7` 映射 `1->k..6->c`，而 `PIECE_KING=0..PAWN=6` → 将显示 `.`、兵显示 `C`，输出全错乱（对照 `CChessUtil.pieceLetter`） | 改 `0->k,1->a,2->b,3->n,4->r,5->c,6->p` 或复用 `Position.FEN_PIECE.charAt(pc)` |
| W13 | `Search.java:390-399,422-436` | `searchRoot` 超时中断后仍写 killer/history 表 | 与 `searchFull` 的 `if (stopped) return ABORTED` 不变量矛盾，污染启发式表 | `if (!stopped && mvResult > 0) setBestMove(...)` |
| W14 | `Position.java:430,1123`、`Search.java:429-431` | 静态共享 `Random` + 随机扰动使 AI 非确定 | 同 FEN 同预算着法不可复现，多线程竞争 | 改 `ThreadLocal<Random>` 或实例字段，去掉结果扰动 |
| W15 | `Search.java:184-187,225-226,271,274,288,341,526` | 搜索热路径每节点 `new int[128]` | 每秒数万节点高频短命对象，GC 压力大 | 按 `Search` 实例或递归深度预分配复用缓冲池 |
| W16 | `GoVariant.java:370-373` | 围棋 AI 提子数重复累加同一敌群 | 落子点相邻两格属同一剩一气敌块时重复计数，高估提子收益 | 用 `visitedGroup` 按群代表点去重 |
| W17 | `GoVariant.java:221-225` | `koSquare` 判定过宽，误禁合法着法 | 提 1 子 + 单子块即设劫点，未验证新落子仅剩一气，误禁回提 | 增加 `countGroupLiberties(b,f,r)==1` 条件 |
| W18 | `Position.java:601-609,552-565,1044-1066` | `fromFen(null)` NPE；`makeMove`/`repStatus` 无历史长度上限 | 绕过门面直调或超 256 半回合未重置时 `ArrayIndexOutOfBoundsException` | 入口判 null，`makeMove` 检查 `moveNum < MAX_MOVE_NUM`，`repStatus` 加 `index>0` |
| W19 | `InternationalChessVariant.java:379-457` | `loadFen` 校验与历史状态不完整 | 不重置 `positionHistory`/`positionKey`；易位/side 字段宽松；不校验王数量 | 提交段同步重置派生字段，严格白名单校验 |
| W20 | `XiangqiVariant.java:102-104` | `setSideToMove` 不更新 Zobrist 键 | 直接写 `sdPlayer`，未异或 `PreGen_zobristKeyPlayer`，污染置换表与开局库 | 调用 `pos.changeSide()` 并校验参数 |

### 网络协议与资源
| 编号 | 位置 | 问题 | 触发 / 影响 | 修复方向 |
|---|---|---|---|---|
| W21 | `ChessInteractC2SPacket.java:66-72`、`SwitchPackets.java:44,126`、`DrawPackets.java:117`、`ChatPackets.java:49` | C2S/S2C 包头缺 `readableBytes` 预检与异常兜底 | 畸形短包抛 `IndexOutOfBoundsException`/`DecoderException` 冒泡至 Netty 管线，断连或刷堆栈（叠加 C1 更严重） | 各 receiver 入口校验最小长度，桥接层统一 `try/catch` 静默丢弃 |
| W22 | `SpectatorListS2CPacket.java:42,67,70,82,105,117-120` | 字符串上限不对称：按字符 clamp vs 按 UTF-8 字节 read | 名字 UTF-8 >64 字节时客户端 `DecoderException: String too long`（正版名 ≤16 ASCII 常规难触发） | 按 UTF-8 字节裁剪，统一 `writeUtf(x, 64)`/`readUtf(64)` |
| W23 | `ChatPackets.java:47-81`、`FabricServerNetworkBridge.java:65-74` | C2S 无频率限制，聊天包有广播放大效应 | 高频发送 `CHESS_CHAT` 刷屏并对 N 人产生 N 次分配发包 | 按 UUID 加最小间隔与计数上限 |
| W24 | `FabricClientNetworkBridge.java:19,42,44-46`、`ModNetwork.java:101-104` | `@Environment(CLIENT)` 类引用 SERVER-only `ServerPlayer`，与自身注释矛盾 | `FabricSender` 把双向方法合并到单接口，两侧被迫实现对方方向；merged 映射下暂可用，严格分离时潜在 `NoClassDefFoundError` | 拆分为 `ServerSender`/`ClientSender` 单方法接口 |

### 客户端 GUI 与本地化
| 编号 | 位置 | 问题 | 触发 / 影响 | 修复方向 |
|---|---|---|---|---|
| W25 | `ActionPopup.java:104-125` | 弹窗宽度未约束按钮行最小宽度 | 短文本确认弹窗（`chipW<128`）按钮溢出边框外，观感破损（命中仍正常） | `chipW = Math.max(w+2*CHIP_PAD_X, 2*BTN_W+2*CHIP_PAD_X+8)` |
| W26 | `lang/en_us.json`、`lang/zh_cn.json` | 中英双缺 11 个代码引用的 i18n key | 落座过远/加入失败/接手空位/旁观/非象棋命令等服务端提示显示原始 key 字符串 | 两份 lang 补齐 11 个 key，CI 校验 `translatable` 字面量 ⊆ lang key |

---

## 四、INFO / 可维护性建议

1. **注释与实现漂移**：`QishengChessFabricServer.java:15-16`（称桥接仍带 SERVER 标注）、`QishengChessFabric.java:24-25`、`ModNetwork.java:13,37`（称 16 个 channel，实为 15 个常量）、`CChessBoardScreen.java:123-128`（称国际象棋仅占位符，实已 8×8 渲染）、`GoVariant.java:41-44,269-272`、`InternationalChessVariant.java:15-24` 等，建议同步。
2. **死代码 / 孤儿资源**：`drawInternationalPlaceholder`（`CChessBoardScreen.java:854-867`）、`position()`（`:724`）、`Util.MIN_MAX` 与 `POP_COUNT_16`、`piece.chess.*` 与 `screen.variant.international.placeholder.*` 共 8 个孤儿 lang key。
3. **接口语义**：`BoardVariant.sideToMove` 注释 `0=red/white,1=black` 与五子棋/围棋 `0=black,1=white` 不一致；`Move.isLegal()` 要求 `src!=dst` 使 placement 变体的 `new Move(sq,sq)` 恒为 false；`InternationalChessVariant.isStalemate` 实际承载 50 步/三次重复/子力不足/逼和四类，建议拆分为 `isDraw()` + `isStalemate()`。
4. **无在线超时判负**：`pvp/` 无回合计时，仅断线判负与认输，挂机不走棋无法自动结束。
5. **纵深防御**：`ChatPackets.Send.receive` 服务端未剥离 `§` 格式化码（当前客户端 `TextSanitizer.strip` 覆盖，无实际注入）；`PopupS2CPacket` 走 `Component.literal` 拼接玩家名绕过 strip；可将 `TextSanitizer` 提至 `common` 在服务端先净化。
6. **生命周期同步**：`/qisheng purge` 与启动 `resetAll` 清服务端会话后不通知在线客户端，需手动退 GUI。

---

## 五、设计层面评价

### 优点
- **清晰的抽象与单一规则入口**：`BoardVariant` + `BoardState` 把 5 个棋种（含 9/19 路围棋）统一到同一套 `GameSession`/`GameLogic` 状态机；`GameLogic` 被 CLI、C2S、GUI 共用，避免规则分叉。
- **服务端权威的业务校验扎实**：动作号白名单、方块类型校验、近旁距离校验、基于服务端 `playerInGame` 反查座位、角色与 `sdPlayer` 校验、求和/换边/认输双方身份校验链路完整。
- **持久化与生命周期有明确设计**：`BoardKey` 维度+坐标区分并做 `BlockPos.immutable()` 防御拷贝；`CChessTileEntity` 延迟 `adopt` 避免 `load()` 污染全局；`onServerStarted` 选在启动而非停止时 `resetAll`；`GameBroadcaster` 每收件人新建 `FriendlyByteBuf` 规避缓冲复用 bug；`PvcController` 仅跨线程传 FEN、回主线程全部重推导。
- **客户端工程化程度高**：S2C 全员 `mc.execute`，`boardState()`/`legalDestinations()` 按 `(fen, selectedSq)` 缓存，棋子标签缓存、头像 LRU+TTL，8 张纹理 RGBA 与 model 引用完全自洽，GUI 纯程序化绘制无资源泄漏风险。

### 结构性缺口与修复路线
| 优先级 | 内容 | 理由 |
|---|---|---|
| P0 | C1（C2S 切回主线程） | 唯一架构级缺陷，是其他并发问题的放大器；修完才能谈公网服务端安全 |
| P0 | C2 / C3（非象棋 NPE） | 两处显式崩溃 + 存档损坏，改动量小、收益高 |
| P1 | C4 / C5 / C6（限着、长将、置换表） | 直接影响对局结果与 AI 正确性 |
| P1 | C7 / C8（国际象棋 GUI 几何与选子） | 国际象棋变体当前不可正常对弈 |
| P1 | C9（reset 权限） | 越权 DoS，注释已承诺权限却未实现 |
| P2 | W1–W9（状态机/持久化一致性） | 提升长局与多变种健壮性 |
| P2 | W10–W20（规则边界与移植正确性） | 补齐输入防御与规则完整性 |
| P3 | W21–W26、INFO（协议防御、i18n、注释） | 工程 polish 与可维护性 |

**总体判断**：业务规则与状态机设计较成熟，但并发线程模型与多变种一致性存在结构性缺口。建议按 P0→P3 顺序推进，优先解决 C1 与两处显式 NPE，可消除绝大多数严重风险。
