# tokaRegions

區域插件：把世界劃分成區域，設定保護模式、購地條件、稅務與公有帳戶，並管理玩家戶籍。

## 保護模式

| 模式 | 誰能建造與互動 |
| --- | --- |
| `open` | 所有人 |
| `protect` | 管理員，以及至少擁有一塊領地的玩家；領地內由領地規則決定 |
| `lock` | 沒有人（含管理員） |

- 允許名單：在 `protect` 區域不需要領地也能動。
- 限制名單：即使區域是 `open` 也不能動。
- 區域外的處理由 `protection.outside` 決定，值同上。
- 水和岩漿、活塞、漏斗、發射器與投擲器不能跨越 `protect` 或 `lock` 區域的邊界；同一區域內、`open` 區域與區域外之間照常運作，不受 `protection.outside` 影響。

## 指令

| 指令 | 說明 | 權限 |
| --- | --- | --- |
| `/region`、`/region info`、`/region list` | 查看區域 | `tokaregions.use` |
| `/region household [cancel]` | 查看戶籍與申請，或取消申請；變更在戶政視窗申請 | `tokaregions.use` |
| `/region household requests`、`approve <玩家>`、`reject <玩家>` | 審核戶籍申請 | `tokaregions.household.admin` |
| `/region set`、`/region add`、`/region delete` | 以選區建立、追加、刪除 | `tokaregions.admin` |
| `/region mode`、`/region allow`、`/region restrict`、`/region unlist` | 保護模式與名單 | `tokaregions.admin` |
| `/region land`、`/region tax`、`/region treasury` | 購地、稅率、公有帳戶 | `tokaregions.admin` |
| `/region affil`、`/region adjust` | 直接設定玩家戶籍、個人稅率調整 | `tokaregions.admin` |
| `/region reload` | 重新讀取設定與語言 | `tokaregions.admin` |

管理員的區域視窗可完成模式、名單與區域外設定。完整指令用 `/region help` 查看。

`tokaregions.use` 預設所有人，`tokaregions.admin`、`tokaregions.household.admin` 預設 OP。購地稅另有 `tokaregions.tax-exempt`（免稅，預設 OP）與 `tokaregions.tax-reduced`（稅率減半，預設無人）。

## 戶政告示牌

需要 tokaSigns。第一行寫 `household`，其餘留空；建立權限為 `tokaSigns.type.household`（預設 OP）。點牌子開啟戶政視窗。

## NPC 按鈕

有 tokaNPC 時，角色包的按鈕可用 `regions.household` 開啟戶政視窗，需 `tokaregions.use`；沒有 tokaNPC 時不受影響。

## 設定 config.yml

- `protection.enforce`、`protection.new-region`、`protection.outside`
- `household.regions`：可登記戶籍的區域；`household.player-change`：玩家能否自行申請，預設關閉
- `household.self-limit`、`wait-hours`、`fee`、`cancel-fee-percent`：申請次數、等待時間、手續費與取消時保留的比例
- `selection.*`、`treasury.currency`

補齊使用 `delete`，`del` 仍可手動輸入；`set` 建立區域，`add` 追加選區，兩者用途不同。

## 依賴

### 必要

| 項目 | 用途 |
| --- | --- |
| Nukkit | 伺服器核心 |

### 選用

| 項目 | 用途 |
| --- | --- |
| tokaDisplay | 名稱標籤顯示戶籍 |
| tokaEconomy | 區域公有帳戶 |
| tokaLand | 把區域規則交給領地 |
| tokaNPC | NPC 按鈕開啟戶政視窗 |
| tokaProfiles | 舊名稱戶籍對應玩家 |
| tokaProtect | 從區域視窗設定保護旗標 |
| tokaSigns | 戶政告示牌 |
| BoundingBoxAPI | 顯示區域外框 |

jar 內已包含，不需另外安裝：tokaStorage（GPL-3.0）、tokaI18n（GPL-3.0）、Gson（Apache-2.0）、SnakeYAML（Apache-2.0）、SQLite JDBC（Apache-2.0）、SLF4J（MIT）。

Java 版本見 `pom.xml`。建置：`build.ps1`。

## 授權

以 [GNU General Public License v3.0](LICENSE) 授權。

Copyright © zisunny104 與貢獻者。


## 指令入口

`/region` 顯示插件簡介與可用入口，`/region help` 查看完整指令說明。
`/region menu` 開啟一般視窗，依原有功能權限提供操作。
後台使用文字指令；視窗需在遊戲內開啟。

## Plan 整合

在 Plan 網頁顯示區域數、戶籍人數與各區人數、領地數，不含座標。欄位：households、claims。管理指令（tokaregions.admin）：`/region plan status`、`/region plan mode <auto|enable|disable>`、`/region plan fields <all|none|欄位...>`。
