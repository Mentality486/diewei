package com.diewei.application.common;

/**
 * 用例编排层通用约定说明（本文件仅作占位文档，不含可执行逻辑）。
 *
 * <h2>为什么有这一层</h2>
 * <p>{@code domain} 只懂「一个聚合内部怎么变」，{@code api} 只懂「HTTP 怎么翻译」。
 * 一个真实用例往往要动多个聚合、跨多个事务边界、调外部模型——这些编排不属于任何一边，
 * 放 {{@code domain}} 会让领域服务依赖模型网关，放 {@code api} 会让控制器持有事务逻辑。
 *
 * <h2>事务边界（MODULE_DESIGN §12）</h2>
 * <ul>
 *   <li>发送消息：消息插入 + seq 更新 + 额度预扣 —— <b>同一事务</b>。</li>
 *   <li>流式结束落库：assistant 消息 + part + usage —— 同一事务；结算在事务后补偿。</li>
 *   <li>账号删除：任务编排多次独立事务，<b>禁止</b>一个大事务。</li>
 * </ul>
 *
 * <h2>依赖禁令（ArchUnit AR-06）</h2>
 * <p>{@code ModelGateway} 与 {@code ContextBuilder} 的实现类只允许本层引用，
 * {@code api} / {@code admin} 层不得直接依赖——否则「换模型要改控制器」就成真了。
 */
public final class PackageInfo {

    private PackageInfo() {
    }
}
