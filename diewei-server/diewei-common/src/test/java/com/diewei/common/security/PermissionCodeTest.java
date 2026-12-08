package com.diewei.common.security;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 权限码常量与数据库种子的比对。
 *
 * <p><b>为什么这条测试必须存在：</b>权限码写错是「静默失效」——
 * 编译器不报错、启动不报错、请求也不报错，只是这个按钮谁都能点，
 * 或者某个接口对所有人都 403。这两种症状都不会让任何一条冒烟失败：
 * 冒烟脚本里的账号恰好是超管（权限全有），永远撞不到「码写错」。
 *
 * <p><b>为什么读迁移文件而不是连库：</b>单测不依赖基础设施。种子数据的
 * 真相源是 {@code database/migrations/V6__initial_data.sql}，直接解析它就是
 * 在比对真相源；连库比对只能证明「这台机器上恰好是那样」，换台机器就绿得没意义。
 *
 * <p>比对三件事：
 * <ol>
 *   <li>{@link PermissionCode#ALL} 与 {@code INSERT INTO permission} 的 code 集合完全一致
 *       （不多不少）——多了是常量表里有库里没有的码（赋权赋不上），
 *       少了是新加了权限没登记常量和种子。</li>
 *   <li>{@code role_permission} 种子引用的每个 code 都在 {@link PermissionCode#ALL} 里——
 *       否则那条 {@code SELECT ... WHERE p.code IN (...)} 会静默少授一条权限。</li>
 *   <li>命名规范 {@code domain:action} 与 {@code ALL} 无重复。</li>
 * </ol>
 */
class PermissionCodeTest {

    /** {@code INSERT INTO permission (code, name, module, action, description) VALUES ... } 里的 code。 */
    private static final Pattern PERMISSION_ROW =
            Pattern.compile("\\('([a-z]+:[a-z]+)',\\s*'[^']*',\\s*'([a-z]+)',\\s*'([A-Z]+)'");

    /** {@code role_permission} 种子里 {@code p.code IN (...)} 列出的 code。 */
    private static final Pattern ROLE_PERMISSION_LIST =
            Pattern.compile("p\\.code IN \\(([^)]*)\\)", Pattern.DOTALL);

    private static final Pattern QUOTED = Pattern.compile("'([^']+)'");

    @Test
    @DisplayName("PermissionCode.ALL 与 V6 种子的 permission 行完全一致")
    void allMatchesSeed() throws IOException {
        List<String> seeded = new ArrayList<>();
        for (String line : migrationLines()) {
            Matcher m = PERMISSION_ROW.matcher(line);
            if (m.find()) {
                seeded.add(m.group(1));
            }
        }
        assertFalse(seeded.isEmpty(), "没能从 V6 里解析出任何 permission 行，格式可能变了");

        Set<String> codeSet = new LinkedHashSet<>(PermissionCode.ALL);
        assertEquals(PermissionCode.ALL.size(), codeSet.size(), "PermissionCode.ALL 里有重复项");

        Set<String> seedSet = new LinkedHashSet<>(seeded);
        assertEquals(seedSet.size(), seeded.size(), "V6 种子里有重复的 permission code");

        assertEquals(seedSet, codeSet,
                "权限码常量与 V6 种子不一致：只在种子里的=" + minus(seedSet, codeSet)
                        + "，只在常量里的=" + minus(codeSet, seedSet));
    }

    @Test
    @DisplayName("role_permission 种子引用的权限码都已登记")
    void rolePermissionSeedsAreKnown() throws IOException {
        Set<String> known = new LinkedHashSet<>(PermissionCode.ALL);
        String sql = String.join("\n", migrationLines());

        Matcher list = ROLE_PERMISSION_LIST.matcher(sql);
        int groups = 0;
        List<String> unknown = new ArrayList<>();
        while (list.find()) {
            groups++;
            Matcher q = QUOTED.matcher(list.group(1));
            while (q.find()) {
                if (!known.contains(q.group(1))) {
                    unknown.add(q.group(1));
                }
            }
        }
        // 六个角色里只有四个用「字面量 IN 列表」赋权：
        // SUPER_ADMIN 是 CROSS JOIN permission（全给），AUDITOR 是 code LIKE '%:read'。
        // 那两种写法天然引用不到未登记的码，所以这里只数得到 4 个块——
        // 断言写成 >=5 会误报（本测试第一版就这么错过一次）。
        assertTrue(groups >= 4, "role_permission 的 IN 列表种子块少于预期（找到 " + groups + " 个）");
        assertTrue(unknown.isEmpty(), "role_permission 引用了未登记的权限码：" + unknown);

        // SUPER_ADMIN 走「全部权限」的 CROSS JOIN：它必须是「全部」而不是一份抄下来的清单，
        // 否则新增权限码时超管自己就先漏了。这一条的失效形态极隐蔽——
        // 新接口对超管也是 403，而超管恰恰是唯一会被冒烟用到的账号。
        assertTrue(sql.contains("r.code = 'SUPER_ADMIN' AND p.deleted_at IS NULL"),
                "SUPER_ADMIN 的赋权块不见了（它必须是「全部权限」的 CROSS JOIN）");
    }

    @Test
    @DisplayName("权限码命名规范为 domain:action，且 action 只有五种")
    void namingConvention() {
        Set<String> actions = Set.of("read", "write", "delete", "execute", "publish");
        for (String code : PermissionCode.ALL) {
            int colon = code.indexOf(':');
            assertTrue(colon > 0 && colon < code.length() - 1,
                    "权限码必须是 domain:action 形式：" + code);
            String domain = code.substring(0, colon);
            String action = code.substring(colon + 1);
            assertTrue(actions.contains(action),
                    "action 只允许 " + actions + "，实际：" + code);
            // module 列与 code 前缀相同（V6 种子如此），不允许出现下划线或大写
            assertTrue(domain.matches("[a-z]+"), "domain 段只允许小写字母：" + code);
        }
    }

    private static List<String> minus(Set<String> a, Set<String> b) {
        List<String> out = new ArrayList<>(a);
        out.removeAll(b);
        return out;
    }

    /** 读 V6 迁移的全部行（含注释行外的一切，解析靠正则过滤）。 */
    private static List<String> migrationLines() throws IOException {
        Path file = repoRoot().resolve("database/migrations/V6__initial_data.sql");
        assertTrue(Files.isRegularFile(file), "找不到 V6 迁移：" + file);
        try (Stream<String> lines = Files.lines(file, StandardCharsets.UTF_8)) {
            return lines.toList();
        }
    }

    /**
     * 从当前模块目录向上找仓库根（含 {@code docs/} 与 {@code database/}）。
     *
     * <p>不用 {@code user.dir} 直接拼 {@code ../..}：Surefire 的工作目录是模块目录，
     * 但 IDE 里跑测试时是仓库根，两种情形都出现过。向上找标志目录对两者都成立。
     */
    private static Path repoRoot() {
        Path dir = Path.of("").toAbsolutePath();
        for (int i = 0; i < 6 && dir != null; i++) {
            if (Files.isDirectory(dir.resolve("database/migrations"))
                    && Files.isDirectory(dir.resolve("docs"))) {
                return dir;
            }
            dir = dir.getParent();
        }
        throw new IllegalStateException("从 " + Path.of("").toAbsolutePath() + " 向上找不到仓库根");
    }
}
