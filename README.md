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

## 指令

| 指令 | 說明 | 權限 |
| --- | --- | --- |
| `/region`、`/region info`、`/region list` | 查看區域 | `tokaregions.use` |
| `/region household` | 查看或變更戶籍 | `tokaregions.use` |
| `/region set`、`/region add`、`/region del` | 以選區建立、追加、刪除 | `tokaregions.admin` |
| `/region mode`、`/region allow`、`/region restrict`、`/region unlist` | 保護模式與名單 | `tokaregions.admin` |
| `/region land`、`/region tax`、`/region treasury` | 購地、稅率、公有帳戶 | `tokaregions.admin` |

管理員的區域視窗可完成模式、名單與區域外設定。完整指令用 `/region help` 查看。

## 設定 config.yml

- `protection.enforce`、`protection.new-region`、`protection.outside`
- `household.villages`、`household.player-change`
- `selection.*`、`treasury.currency`

## 相依

BoundingBoxAPI、tokaProfiles、tokaEconomy、tokaLand 為選用。建置：`build.ps1`。
