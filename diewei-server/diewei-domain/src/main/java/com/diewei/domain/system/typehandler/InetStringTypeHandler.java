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
 * PostgreSQL {@code inet} 列与 Java {@code String} 之间的转换。
 *
 * <p>存在的理由与 {@link JsonbStringTypeHandler} 相同，是同一类问题的第二个受害者：
 * JDBC 把 Java {@code String} 默认按 {@code VARCHAR} 绑定，PG 发现目标列是 {@code inet}
 * 就拒绝——{@code column "ip_address" is of type inet but expression is of type character varying}。
 * 这条错误发生在<b>插入会话行</b>的时候，表现为登录返回 1007，用户完全无从理解。
 *
 * <p>不引 {@code PGobject}：驱动在 domain 模块是 runtime 作用域，编译期不该依赖驱动 API。
 * 用 {@link Types#OTHER} 让 PG 按目标列类型自行做输入转换，字符串格式由我们保证合法
 * （见 {@code ClientAddresses}——它保证要么是地址，要么是 NULL，绝不写 {@code "unknown"}）。
 */
@MappedTypes(String.class)
@MappedJdbcTypes(value = JdbcType.OTHER, includeNullJdbcType = true)
public class InetStringTypeHandler extends BaseTypeHandler<String> {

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
}
