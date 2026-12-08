package com.diewei.application.admin.model;

import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;
import com.diewei.common.api.PageQuery;
import com.diewei.domain.system.mapper.ModelUsageMapper;
import com.diewei.domain.system.model.ModelFailureRow;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * 后台「模型调用失败」查询服务（第 9 批）。
 *
 * <p><b>数据来源是 {@code model_usage} 而不是另一张失败表</b>：{@code model_usage}
 * 每次调用都写一行（成功与失败都写），{@code status} 区分结果。单独建失败表会带来
 * 「同一件事两处记账」的老问题——对账时两边不一致，谁也不知道该信谁。
 *
 * <p><b>为什么时间范围是必填（服务内兜底成最近 24 小时）</b>：{@code model_usage} 是按
 * {@code created_at} 月分区的表，不带时间条件的查询会扫全部子分区，
 * 在真实数据量下就是一次事故。默认给 24 小时既够排障，又让查询命中单个分区。
 * 这与契约 {@code from/to} 可为空的写法并不矛盾：不传就按默认窗口。
 *
 * <p><b>这个接口不含 prompt 与回复正文</b>：契约 {@code ModelFailureDto} 里只有
 * {@code modelCode / userId / errorCode / latencyMs / requestId / createdAt}。
 * 管理员默认不可读用户私人内容（安全红线），失败记录只回答「谁、什么时候、
 * 哪个模型、什么错误、慢不慢」。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdminModelFailureService {

    private final ModelUsageMapper modelUsageMapper;
    private final Clock clock;

    /** 不传时间范围时默认回看的窗口。 */
    private static final Duration DEFAULT_WINDOW = Duration.ofHours(24);

    /**
     * 分页查询失败的模型调用。
     *
     * @param modelCode 模型 code（可空）
     * @param errorCode 错误码（可空，如 {@code 1601}）
     * @param from      起始时间（含），可空
     * @param to        结束时间（不含），可空
     */
    public AdminModelViews.ModelFailureList list(String modelCode,
                                                 String errorCode,
                                                 Instant from,
                                                 Instant to,
                                                 PageQuery page) {
        PageQuery query = page == null ? PageQuery.first() : page;
        String dbModelCode = AdminModelViews.trimToNull(modelCode);
        String dbErrorCode = AdminModelViews.trimToNull(errorCode);

        Instant toInstant = to == null ? clock.instant() : to;
        Instant fromInstant = from == null ? toInstant.minus(DEFAULT_WINDOW) : from;
        if (!fromInstant.isBefore(toInstant)) {
            throw new BizException(ErrorCode.INVALID_PARAM,
                    "from 必须早于 to（区间左闭右开），实际 from=" + fromInstant + " to=" + toInstant,
                    Map.of("field", "from"));
        }

        List<ModelFailureRow> rows = modelUsageMapper.listFailures(
                null, dbModelCode, dbErrorCode, fromInstant, toInstant, query.size(), query.offset());
        long total = modelUsageMapper.countFailures(
                null, dbModelCode, dbErrorCode, fromInstant, toInstant);
        log.debug("后台查询模型失败记录 modelCode={} errorCode={} from={} to={} total={}",
                dbModelCode, dbErrorCode, fromInstant, toInstant, total);
        return AdminModelViews.ModelFailureList.of(rows, total, query.page(), query.size());
    }
}
