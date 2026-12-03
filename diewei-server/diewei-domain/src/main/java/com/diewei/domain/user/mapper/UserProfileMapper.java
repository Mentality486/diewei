package com.diewei.domain.user.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.diewei.domain.user.entity.UserProfile;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 用户资料 Mapper（{@code user_profile}）。
 */
@Mapper
public interface UserProfileMapper extends BaseMapper<UserProfile> {

    /** 按用户取资料；已逻辑删除的排除。 */
    @Select("""
            SELECT * FROM user_profile
             WHERE user_id = #{userId} AND deleted_at IS NULL
             LIMIT 1
            """)
    UserProfile findByUserId(@Param("userId") Long userId);
}
