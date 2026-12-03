package com.diewei.common.util;

import com.diewei.common.api.BizException;
import com.diewei.common.api.ErrorCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

/**
 * 密码规则与邮箱规范化的边界。
 *
 * <p>密码这条规则被契约拆成两套（端用户 ≥10 位含字母数字、管理员 ≥12 位且四类中三类），
 * 任何一条判错的表现都是「用户注册不了」或「弱密码能过」，所以逐条钉死。
 *
 * <p>更要紧的是<b>两套规则不能合并</b>：{@code abcd123456} 对端用户合规、对管理员不合规。
 * 如果哪天有人把它们「统一成更严格的那条」，这条用例会立刻红——这正是它存在的意义。
 */
@DisplayName("Passwords 与 Emails 规则")
class PasswordsTest {

    @Test
    @DisplayName("端用户：10 位含字母数字通过")
    void userPasswordAccepted() {
        assertThat(Passwords.describeUserPasswordProblem("abcd123456")).isNull();
        assertThat(Passwords.describeUserPasswordProblem("SmokePass123")).isNull();
        assertThatCode(() -> Passwords.checkUserPassword("SmokePass123")).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("端用户：不足 10 位被拒，且提示写明位数")
    void userPasswordTooShort() {
        assertThat(Passwords.describeUserPasswordProblem("abc12345")).isEqualTo("密码至少 10 位");
    }

    @Test
    @DisplayName("端用户：纯字母 / 纯数字被拒（必须同时含）")
    void userPasswordNeedsBothKinds() {
        assertThat(Passwords.describeUserPasswordProblem("abcdefghij")).isEqualTo("密码需同时包含字母与数字");
        assertThat(Passwords.describeUserPasswordProblem("1234567890")).isEqualTo("密码需同时包含字母与数字");
    }

    @Test
    @DisplayName("端用户：超过 128 位被拒（上限防 Argon2 长输入 DoS）")
    void userPasswordTooLong() {
        String tooLong = "a1".repeat(65);
        assertThat(tooLong.length()).isEqualTo(130);
        assertThat(Passwords.describeUserPasswordProblem(tooLong)).isEqualTo("密码不能超过 128 位");
    }

    @Test
    @DisplayName("端用户：null 与空串被拒而不是 NPE")
    void userPasswordNullSafe() {
        assertThat(Passwords.describeUserPasswordProblem(null)).isEqualTo("密码至少 10 位");
        assertThat(Passwords.describeUserPasswordProblem("")).isEqualTo("密码至少 10 位");
    }

    @Test
    @DisplayName("管理员：12 位含三类字符通过")
    void adminPasswordAccepted() {
        assertThatCode(() -> Passwords.checkAdminPassword("AdminPass123")).doesNotThrowAnyException();
        assertThatCode(() -> Passwords.checkAdminPassword("AdminPass12!")).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("管理员：只有两类被拒，错误码是 1102")
    void adminPasswordNeedsThreeKinds() {
        BizException e = catchThrowableOfType(
                () -> Passwords.checkAdminPassword("abcd123456"), BizException.class);
        assertThat(e).isNotNull();
        assertThat(e.errorCode()).isEqualTo(ErrorCode.PASSWORD_TOO_WEAK);
        assertThat(e.displayMessage()).contains("至少三类");
    }

    @Test
    @DisplayName("管理员：不足 12 位被拒")
    void adminPasswordTooShort() {
        assertThatThrownBy(() -> Passwords.checkAdminPassword("Abc12345678"))
                .isInstanceOf(BizException.class);
    }

    @Test
    @DisplayName("两套规则不同：端用户合规的密码管理员未必合规")
    void twoRuleSetsAreDistinct() {
        // 这是本类最重要的一条：合并两套规则会让这行断言变红
        assertThat(Passwords.describeUserPasswordProblem("abcd123456")).isNull();
        assertThatThrownBy(() -> Passwords.checkAdminPassword("abcd123456"))
                .isInstanceOf(BizException.class);
    }

    @Test
    @DisplayName("Emails：normalize 去空白并小写")
    void emailsNormalize() {
        assertThat(Emails.normalize("  Alice@Example.COM ")).isEqualTo("alice@example.com");
        assertThat(Emails.normalize(null)).isNull();
    }

    @Test
    @DisplayName("Emails：isAcceptable 拒明显非法输入")
    void emailsAcceptable() {
        assertThat(Emails.isAcceptable("alice@example.com")).isTrue();
        assertThat(Emails.isAcceptable("ALICE@Example.com")).isTrue();
        assertThat(Emails.isAcceptable("no-at-sign")).isFalse();
        assertThat(Emails.isAcceptable("a@b")).isFalse();
        assertThat(Emails.isAcceptable("a b@example.com")).isFalse();
        assertThat(Emails.isAcceptable(null)).isFalse();
        assertThat(Emails.isAcceptable("")).isFalse();
    }

    @Test
    @DisplayName("Emails.mask 保留域名、只露首字符")
    void emailsMask() {
        assertThat(Emails.mask("zhangsan@example.com")).isEqualTo("z***@example.com");
        assertThat(Emails.mask("a@b.com")).isEqualTo("a***@b.com");
        assertThat(Emails.mask(null)).isNull();
        assertThat(Emails.mask("not-an-email")).isEqualTo("not-an-email");
    }
}
