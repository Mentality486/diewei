package com.diewei.application.admin.system;

import com.diewei.common.port.ExpiringStore;
import com.diewei.common.port.StorageGateway;
import com.diewei.domain.model.entity.ModelProvider;
import com.diewei.domain.model.mapper.ModelProviderMapper;
import com.diewei.domain.system.mapper.AdminDashboardMapper;
import com.diewei.domain.system.model.DashboardCountRow;
import com.diewei.gateway.ModelGateway;
import com.diewei.gateway.provider.ModelProviderAdapter;
import com.diewei.gateway.route.ModelRoute;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * 后台数据总览与健康检查（第 9 批，{@code GET /admin/dashboard/overview} 与
 * {@code GET /admin/dashboard/health}）。
 *
 * <p><b>总览的每个数字都必须真查</b>：这是一块给运营看板用的屏幕，一个硬编码的
 * 桩数字会让「用户涨了没有」「任务是不是积压了」这两个判断彻底失效，
 * 而看板恰恰是唯一会被人长期盯着的界面。所以八个计数全部来自
 * {@link AdminDashboardMapper#countOverview}，一条 SQL 一个快照。
 *
 * <p><b>健康检查的立场是「宁可报错，不可谎报 UP」</b>：探活的全部价值在于
 * 「它说没事就一定没事」。任何一次把异常吞掉当 UP 的实现，都会在真正出故障时
 * 让运维先怀疑监控而不去查组件——那比没有监控更糟。所以四个组件各自真打一次，
 * 失败就 DOWN 并把异常摘要一并返回。
 *
 * <p><b>为什么 model-gateway 的探活要单独加一层超时线程</b>：其余三个组件都是
 * 本机或内网的一次短往返（毫秒级），而模型网关要跨公网打一次 HTTP。
 * 适配器内部虽然已有 10 秒的连接超时，但那是「连接/读」级别的；
 * 上游若接受连接后慢慢吐字节，10 秒只是每一次读的上限。健康检查是编排层
 * 与服务发现用的，它必须在一个可预期的时间内一定返回，否则探活请求自己
 * 堆积起来会占满 Tomcat 线程。故这里用一个带 {@code get(timeout)} 的
 * 虚拟线程把它整体框住，超时就 DOWN。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdminDashboardService {

    /**
     * 单次健康检查里 model-gateway 的最长等待。
     *
     * <p>取 5 秒而不是更短：本地网关一次 {@code /v1/models} 通常 50ms 内返回，
     * 5 秒足够覆盖一次冷启动的 TLS 握手；而编排层探活的超时一般在 10~30 秒，
     * 留一半余量给其余三个组件与序列化，整次请求仍能在 10 秒内结束。
     */
    private static final long MODEL_PROBE_TIMEOUT_MS = 5_000L;

    /** 传给网关的 route 超时上限：与上面的整体超时同量级，避免适配器自己先等太久。 */
    private static final int MODEL_PROBE_ROUTE_TIMEOUT_MS = 5_000;

    /** Redis 探活用的键。只读不写，不会在缓存里留下垃圾。 */
    private static final String REDIS_PROBE_KEY = "diewei:health:probe";

    /** 对象存储探活用的键前缀。指向一个几乎不可能存在的对象，靠「404 也算通」判活。 */
    private static final String STORAGE_PROBE_KEY = "_health/probe-not-exist";

    /** 探活失败原因的最大长度：契约里 message 是给人看的，超长会撑爆后台表格。 */
    private static final int MAX_MESSAGE_LENGTH = 200;

    private final AdminDashboardMapper dashboardMapper;
    private final ExpiringStore expiringStore;
    private final StorageGateway storageGateway;
    private final ModelGateway modelGateway;
    private final ModelProviderMapper providerMapper;
    private final Clock clock;

    // =========================================================================
    // 数据总览
    // =========================================================================

    /**
     * 数据总览（{@code GET /admin/dashboard/overview}）。
     *
     * <p>「今日」按 UTC 自然日切分，起止都由 {@link Clock} 算出后传进 SQL。
     * 不让 SQL 写 {@code now()}：容器的数据库会话时区与 JVM 时区不一定一致，
     * 而「今天」这件事必须在应用侧只有一个定义（全仓统一 UTC）。
     */
    public AdminSystemViews.DashboardOverviewView overview() {
        Instant todayStart = todayStart();
        Instant tomorrowStart = todayStart.plus(Duration.ofDays(1));
        DashboardCountRow row = dashboardMapper.countOverview(todayStart, tomorrowStart);
        return AdminSystemViews.DashboardOverviewView.of(row);
    }

    /** 今日起点（UTC 零点）。 */
    private Instant todayStart() {
        return LocalDate.now(clock).atStartOfDay(ZoneOffset.UTC).toInstant();
    }

    // =========================================================================
    // 健康检查
    // =========================================================================

    /**
     * 健康检查（{@code GET /admin/dashboard/health}）。
     *
     * <p>四个组件依次真探，任何一个失败都只影响它自己那一行；整体状态由
     * {@link AdminSystemViews.HealthView#of} 汇总（全绿 UP / 部分 DEGRADED / 全挂 DOWN）。
     *
     * <p><b>刻意串行而不是并行探</b>：三个内网组件各自只要几毫秒，并行的收益
     * 抵不上「每来一次健康检查就开三个线程」的成本——而健康检查是被编排层
     * 高频调用的接口。唯一的慢组件（模型网关）已经用超时框住。
     */
    public AdminSystemViews.HealthView health() {
        List<AdminSystemViews.HealthComponentView> components = new ArrayList<>(4);
        components.add(probePostgres());
        components.add(probeRedis());
        components.add(probeObjectStorage());
        components.add(probeModelGateway());
        return AdminSystemViews.HealthView.of(components, clock.instant());
    }

    /**
     * 数据库探活：一次 {@code SELECT 1}。
     *
     * <p>连接池取不到连接会在这里抛异常（{@code CannotGetJdbcConnectionException}），
     * 那就是真实的 DOWN，不捕获成「未知状态」也不吞掉。
     */
    private AdminSystemViews.HealthComponentView probePostgres() {
        long start = System.nanoTime();
        try {
            dashboardMapper.ping();
            return AdminSystemViews.HealthComponentView.up(
                    AdminSystemViews.COMPONENT_POSTGRES, elapsedMs(start));
        } catch (RuntimeException e) {
            log.warn("健康检查：postgres 探活失败：{}", e.toString());
            return AdminSystemViews.HealthComponentView.down(
                    AdminSystemViews.COMPONENT_POSTGRES, elapsedMs(start), abbreviate(e));
        }
    }

    /**
     * Redis 探活：读一个不存在的键。
     *
     * <p>用 {@code get} 而不是 {@code set}：探活每秒可能被调多次，每写一次
     * 就在缓存里留一个键（哪怕是带 TTL 的）。读一个不存在的键在 Redis 里是
     * {@code EXISTS} 级的开销，而连接断了同样抛异常。
     *
     * <p>{@code RedisExpiringStore} 的约定是「不吞异常」，所以这里能拿到真实的
     * 连接失败原因；返回 {@code Optional.empty()} 是合法结果（键不存在 = 通）。
     */
    private AdminSystemViews.HealthComponentView probeRedis() {
        long start = System.nanoTime();
        try {
            expiringStore.get(REDIS_PROBE_KEY);
            return AdminSystemViews.HealthComponentView.up(
                    AdminSystemViews.COMPONENT_REDIS, elapsedMs(start));
        } catch (RuntimeException e) {
            log.warn("健康检查：redis 探活失败：{}", e.toString());
            return AdminSystemViews.HealthComponentView.down(
                    AdminSystemViews.COMPONENT_REDIS, elapsedMs(start), abbreviate(e));
        }
    }

    /**
     * 对象存储探活：对一个必然不存在的键做 {@code stat}。
     *
     * <p><b>为什么「404 也算通」</b>：{@code stat} 的语义是「这个对象在不在」，
     * 它需要一次真实的 HEAD 往返 + 签名校验，足以证明「端点可达、凭据有效、
     * 桶权限正常」。而为了让 404 变成 200 而特意写一个探针对象，会在桶里
     * 留下一个与业务无关的垃圾文件，还得有人定期清理。
     *
     * <p>{@code S3StorageGateway} 已经把 {@code NoSuchKey}/404 归成
     * {@code Optional.empty()}，所以这里只需要判「有没有抛异常」。
     */
    private AdminSystemViews.HealthComponentView probeObjectStorage() {
        long start = System.nanoTime();
        try {
            storageGateway.stat(STORAGE_PROBE_KEY);
            return AdminSystemViews.HealthComponentView.up(
                    AdminSystemViews.COMPONENT_OBJECT_STORAGE, elapsedMs(start));
        } catch (RuntimeException e) {
            log.warn("健康检查：object-storage 探活失败：{}", e.toString());
            return AdminSystemViews.HealthComponentView.down(
                    AdminSystemViews.COMPONENT_OBJECT_STORAGE, elapsedMs(start), abbreviate(e));
        }
    }

    /**
     * 模型网关探活：挑一个启用的供应商，用它的连接信息打一次上游。
     *
     * <p><b>为什么用「第一个启用的供应商」而不是某个固定模型</b>：健康检查要回答
     * 的是「网关这条路还通不通」，而不是「某一个具体模型能不能用」。库里
     * {@code listEnabled()} 已按 {@code sort_order} 排好，第一个就是运营指定
     * 的首选供应商。若一个启用的都没有，那不是「探活失败」，而是「没配」——
     * 同样报 DOWN，但 message 要说清楚是配置问题而不是网络问题。
     *
     * <p><b>整段放在带超时的虚拟线程里跑</b>：见类注释。超时后取消任务并返回
     * DOWN，绝不为了「等它回来」而把 HTTP 线程挂住。
     */
    private AdminSystemViews.HealthComponentView probeModelGateway() {
        long start = System.nanoTime();
        ModelProvider provider;
        try {
            List<ModelProvider> enabled = providerMapper.listEnabled();
            provider = enabled == null || enabled.isEmpty() ? null : enabled.get(0);
        } catch (RuntimeException e) {
            log.warn("健康检查：读取供应商失败：{}", e.toString());
            return AdminSystemViews.HealthComponentView.down(
                    AdminSystemViews.COMPONENT_MODEL_GATEWAY, elapsedMs(start), abbreviate(e));
        }
        if (provider == null) {
            return AdminSystemViews.HealthComponentView.down(
                    AdminSystemViews.COMPONENT_MODEL_GATEWAY, elapsedMs(start),
                    "未配置启用的模型供应商（model_provider.status=ENABLED 为空）");
        }

        ModelRoute route = routeOf(provider);
        ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
        // 显式声明成 Callable：ExecutorService 同时有 submit(Runnable) 与 submit(Callable)，
        // 而 `() -> methodReturningValue()` 这种「方法调用表达式」对两者都成立
        // （Java 允许用语句表达式实现 void 方法），不显式类型会撞上重载歧义编译不过。
        Callable<ModelProviderAdapter.CapabilityProbe> task = () -> modelGateway.probe(route);
        Future<ModelProviderAdapter.CapabilityProbe> future = executor.submit(task);
        try {
            ModelProviderAdapter.CapabilityProbe probe = future.get(MODEL_PROBE_TIMEOUT_MS, TimeUnit.MILLISECONDS);
            long elapsed = elapsedMs(start);
            if (probe == null) {
                // 适配器返回 null 说明实现有问题；不能当成功，否则探活失效。
                return AdminSystemViews.HealthComponentView.down(
                        AdminSystemViews.COMPONENT_MODEL_GATEWAY, elapsed, "网关探活未返回结果");
            }
            if (probe.ok()) {
                return AdminSystemViews.HealthComponentView.up(
                        AdminSystemViews.COMPONENT_MODEL_GATEWAY, elapsed);
            }
            return AdminSystemViews.HealthComponentView.down(
                    AdminSystemViews.COMPONENT_MODEL_GATEWAY, elapsed,
                    abbreviate("上游 " + provider.getCode() + " 探活失败：" + probe.status()
                            + (probe.message() == null ? "" : " - " + probe.message())));
        } catch (TimeoutException e) {
            future.cancel(true);
            log.warn("健康检查：model-gateway 探活超时（{}ms）", MODEL_PROBE_TIMEOUT_MS);
            return AdminSystemViews.HealthComponentView.down(
                    AdminSystemViews.COMPONENT_MODEL_GATEWAY, elapsedMs(start),
                    "探活超时（超过 " + MODEL_PROBE_TIMEOUT_MS + "ms 未返回）");
        } catch (InterruptedException e) {
            // 恢复中断标志：即便这一次是「被中断」，也要让上层线程知道有人要它停。
            Thread.currentThread().interrupt();
            future.cancel(true);
            return AdminSystemViews.HealthComponentView.down(
                    AdminSystemViews.COMPONENT_MODEL_GATEWAY, elapsedMs(start), "探活被中断");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            log.warn("健康检查：model-gateway 探活失败：{}", cause.toString());
            return AdminSystemViews.HealthComponentView.down(
                    AdminSystemViews.COMPONENT_MODEL_GATEWAY, elapsedMs(start), abbreviate(cause));
        } finally {
            // shutdownNow 不等待：任务本身已被 cancel(true)，这里再 join 一次只会
            // 把「已超时的请求」重新拖住——那就等于超时白做了。
            executor.shutdownNow();
        }
    }

    /**
     * 用供应商的连接元数据拼一条 {@link ModelRoute}。
     *
     * <p>与 {@code ApiKeyService} 的测试路径同构：{@code modelId} 为 null（这条 route
     * 不对应任何模型目录行，只用来探测连通性），{@code apiKey} 为 null（平台 Key 的
     * 解析属于业务决策，探活只需要知道「端点通不通」；本地网关也确实无需鉴权）。
     * {@code maxRetries=0}：探活失败就是失败，重试只会让健康检查更慢。
     */
    private static ModelRoute routeOf(ModelProvider provider) {
        return new ModelRoute(
                null,
                provider.getCode(),
                provider.getCode(),
                protocolOf(provider.getProtocol()),
                provider.getBaseUrl(),
                provider.getApiPath(),
                provider.getAuthType(),
                null,
                MODEL_PROBE_ROUTE_TIMEOUT_MS,
                0,
                Boolean.TRUE.equals(provider.getSupportsStream()),
                Map.of(),
                ModelRoute.MODE_PLATFORM);
    }

    /**
     * 库里的协议名 → 适配器枚举。
     *
     * <p>与 {@code ApiKeyService.protocolOf} 保持同一份映射（不抽公共方法的原因：
     * 那是 BYOK 测试路径，这是平台探活路径，两处对「未知协议」的兜底不同——
     * 那里按 OPENAI 兜底是因为用户填错时给出真实的上游错误更有帮助，
     * 这里同样按 OPENAI 兜底，异常会被适配器变成 UNREACHABLE，不会静默当成功）。
     */
    private static ModelProviderAdapter.ProviderProtocol protocolOf(String dbProtocol) {
        if (dbProtocol == null || dbProtocol.isBlank()) {
            return ModelProviderAdapter.ProviderProtocol.OPENAI;
        }
        return switch (dbProtocol.trim().toUpperCase(java.util.Locale.ROOT)) {
            case "ANTHROPIC" -> ModelProviderAdapter.ProviderProtocol.ANTHROPIC;
            case "GEMINI" -> ModelProviderAdapter.ProviderProtocol.GEMINI;
            default -> ModelProviderAdapter.ProviderProtocol.OPENAI;
        };
    }

    /** 耗时（毫秒）。负数不可能，但 {@code nanoTime} 跨越还是兜一下。 */
    private static long elapsedMs(long startNanos) {
        long millis = (System.nanoTime() - startNanos) / 1_000_000L;
        return Math.max(millis, 0L);
    }

    /**
     * 把异常压成一行可读的 message。
     *
     * <p>只取最内层的原因而不是整个 cause 链：健康检查的 message 会显示在后台表格
     * 的一个格子里，一串 {@code Caused by} 会把表格撑爆，而真正有用的那句
     * （「Connection refused」）总是在最内层。
     */
    private static String abbreviate(Throwable error) {
        Throwable root = error;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        String text = root.getClass().getSimpleName()
                + (root.getMessage() == null ? "" : "：" + root.getMessage());
        return abbreviate(text);
    }

    /** 截断到 {@link #MAX_MESSAGE_LENGTH}，并把连续空白折成单个空格。 */
    private static String abbreviate(String raw) {
        if (raw == null) {
            return null;
        }
        String collapsed = raw.trim().replaceAll("\\s+", " ");
        return collapsed.length() <= MAX_MESSAGE_LENGTH
                ? collapsed
                : collapsed.substring(0, MAX_MESSAGE_LENGTH) + "…";
    }
}
