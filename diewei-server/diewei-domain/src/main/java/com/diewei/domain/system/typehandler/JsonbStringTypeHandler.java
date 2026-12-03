package com.diewei.domain.system.typehandler;

import org.apache.ibatis.type.BaseTypeHandler;
import org.apache.ibatis.type.JdbcType;
import org.apache.ibatis.type.MappedJdbcTypes;
import org.apache.ibatis.type.MappedTypes;

import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;

/**
 * 把 Java 的 JSON 文本（{@code String}）写入 PostgreSQL 的 {@code jsonb} 列。
 *
 * <p><b>为什么需要它</b>：把 {@code String} 直接绑到 {@code jsonb} 列上，PG 的 JDBC
 * 驱动会按 {@code varchar} 发送，服务端回
 * {@code column "detail" is of type jsonb but expression is of type character varying}，
 * 整条 INSERT 失败。这是阶段 6 第一次真跑冒烟时抓到的缺陷——单测里用 H2 或不起库时
 * 永远发现不了，因为只有真 PG 才会做这个类型检查。
 *
 * <p><b>为什么用 {@code Types.OTHER} 而不是 {@code PGobject}</b>：{@code PGobject} 是
 * {@code org.postgresql:postgresql} 里的类，而本模块对它是 {@code runtime} 作用域
 * （只有驱动在运行期需要它，编译期不该依赖具体驱动的 API）。{@code Types.OTHER}
 * 让驱动把参数当作「未知类型」发给服务端，由 PG 按目标列类型自行转换——不引入编译期
 * 驱动依赖，也不需要自己拼 {@code PGobject} 的 {@code type} 字段。
 *
 * <p><b>只用于写入与回读</b>：读回来仍是 JSON 文本，不做反序列化。业务方若要对象树，
 * 自己用 Jackson 解析——保持「库里是 JSON、Java 里是文本」这一条规则，
 * 避免出现「写进去是 Map、查出来是 String」的不一致。
 */
@MappedTypes(String.class)
@MappedJdbcTypes(value = JdbcType.OTHER, includeNullJdbcType = true)
public class JsonbStringTypeHandler extends BaseTypeHandler<String> {

    /** 空值兜底：jsonb 列在本项目里都是 NOT NULL DEFAULT '{}'，写 null 会触发约束。 */
    private static final String EMPTY_JSON_OBJECT = "{}";

    @Override
    public void setNonNullParameter(PreparedStatement ps, int i, String parameter, JdbcType jdbcType)
            throws SQLException {
        ps.setObject(i, parameter, Types.OTHER);
    }

    @Override
    public String getNullableResult(ResultSet rs, String columnName) throws SQLException {
        return rs.getString(columnName);
    }

    @Override
    public String getNullableResult(ResultSet rs, int columnIndex) throws SQLException {
        return rs.getString(columnIndex);
    }

    @Override
    public String getNullableResult(CallableStatement cs, int columnIndex) throws SQLException {
        return cs.getString(columnIndex);
    }

    /** 供实体在写入前归一空值，避免 NOT NULL 列拒绝 null。 */
    public static String orEmptyObject(String json) {
        return (json == null || json.isBlank()) ? EMPTY_JSON_OBJECT : json;
    }
}
