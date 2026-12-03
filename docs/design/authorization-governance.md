# 门户和个人确认关联治理（V16）

C06中有依据地纠正关联的实现，不能替代成果归并及人物/机构弱匹配复核。管理员查找当前门户账号后核对门户、成果及绑定编号，填写原因和HTTP/HTTPS证据，执行解除门户或撤销单项确认。不得借此直接授予门户；后续管理权仍走原申请审核流程。解除门户不改变独立科研身份、公共元数据、来源署名或其他账号的贡献。

portal_binding新增独立binding_id，既有记录迁移时生成；所有新增写入显式指定user_id/scholar_id。重新授权获得新编号，旧请求不能撤销重新建立的授权。单项撤销带outcome binding_id和annotationVersion；本人编辑或重新确认后，旧操作拒绝。账号行锁与现有申请、本人附加信息保存共用，归档及解除在同事务内完成。

authorization_change存请求幂等哈希、目标独立ID、原绑定、原因、依据、操作者、归档数量和时间，不包含个人说明。outcome_binding_archive保存原贡献角色、完整标签/说明/排序及版本。管理员查询不返回私有说明，归档接口仅登录本人USER/RESEARCHER访问，ADMIN也不能读取他人的说明归档。归档失败回滚所有关联与审计；相同请求编号及内容重试不重复归档。

公开个人统计使用当前有效确认，不缓存只按目录版本的确认集合；解除后立即更新。公共目录仍按规范成果计一次，旧目录不恢复已解除的授权。本人在失效成果入口查看保留说明与治理原因，后来重新确认从新附加信息开始，旧归档继续可读。

接口：GET /api/admin/authorizations?q=&page=0&size=20（最多100条，深度10,000），GET /api/admin/authorizations/{userId}，POST同路径`{requestKey,action:UNBIND_PORTAL|REVOKE_OUTCOME,bindingId,annotationVersion,reason,evidenceUrl}`。GET /api/me/outcome-archives返回仅本人归档。桌面管理员申请管理页有“关联授权治理”入口，先查找/核对，再填依据；解除整个门户需要明确勾选处理范围。

专项验证覆盖单项与整体解除、即时统计、完整说明、重新授权/确认旧编号保护、个人编辑冲突、对象隔离、归档失败回滚/重试、并发撤销。原生具名流程authorization-native-revoke-unbind-and-private-archive核对两个治理表单及本人归档。最终结果持续记录于总台账，未取得远端证据前不记全部通过。
