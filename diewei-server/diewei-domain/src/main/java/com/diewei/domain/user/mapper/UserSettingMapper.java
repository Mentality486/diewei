package com.diewei.domain.user.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.diewei.domain.user.entity.UserSetting;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 用户设置 Mapper（{@code user_setting}）。
 */
@Mapper
public interface UserSettingMapper extends BaseMapper<UserSetting> {

    /** 按用户取设置；已逻辑删除的排除。 */
    @Select("""
            SELECT * FROM user_setting
             WHERE user_id = #{userId} AND deleted_at IS NULL
             LIMIT 1
            """)
    UserSetting findByUserId(@Param("userId") Long userId);
}
