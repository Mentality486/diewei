package com.diewei.domain.memory.entity;

import lombok.Getter;
import lombok.Setter;

/**
 * 语义检索的单行结果：记忆 id + 余弦相似度。
 *
 * <p><b>为什么不是 record</b>：MyBatis 映射 record 需要编译期 {@code -parameters}
 * 且构造器参数顺序必须与列顺序一致，本仓库没有开该编译参数（
 * {@code AgentGrowthProbeMapper.TopicWeight} 当初就是因为这个改成可变 POJO 的）。
 * 用 {@code @Getter @Setter} 的普通类，MyBatis 走 no-arg 构造 + setter，稳。
 *
 * <p>只带 id 与 score 是有意的：完整记忆内容由调用方按 id 二次取，
 * 避免把 {@code embedding} 之类的重列再拉一遍。
 */
@Getter
@Setter
public class MemoryScore {

    private Long id;

    private Double score;
}
