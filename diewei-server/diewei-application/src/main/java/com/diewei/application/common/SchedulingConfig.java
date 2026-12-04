package com.diewei.application.common;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 开启 {@code @Scheduled}。
 *
 * <p><b>为什么现在才加</b>：{@code StaleTurnReaper} 是第一个真正需要定时执行的任务。
 * 它回收「发起了流式对话但客户端从未消费票据」的助手消息——不回收的话，
 * 那条消息永远停在 {@code PENDING}，预扣的额度也永远不退。
 *
 * <p><b>为什么放在 application 而不是 boot</b>：任务本身在 application 层，
 * 开关跟着它走；boot 只负责起进程，不该知道有哪些后台任务。
 *
 * <p>开关默认开（{@code enabled} 未配置时为 true），测试里可用
 * {@code diewei.chat.reaper-enabled=false} 关掉，避免调度线程干扰断言。
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = "diewei.chat.reaper-enabled", havingValue = "true", matchIfMissing = true)
public class SchedulingConfig {
}
