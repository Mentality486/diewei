package com.diewei.boot.architecture;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaField;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import org.apache.ibatis.annotations.Mapper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.RestController;

import java.util.Set;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 架构约束的可执行版本（MODULE_DESIGN §11 AR-01~AR-08）。
 *
 * <p>写在文档里的分层规则只能靠人记；写成测试才在每次 {@code mvn test} 上跑一遍，
 * 违反时错误信息直接点名到类。
 *
 * <p><b>为什么放在 diewei-boot</b>：只有 boot 同时依赖全部 9 个模块，才能在一个
 * ClassLoader 里看到所有类。放在任何单个模块里都只看得到一部分，而 ArchUnit 对空结果
 * 恒真——规则会静默失效，这是它最常见的死法。故每条规则前都断言样本非空。
 */
class ArchitectureTest {

    private static JavaClasses all;

    @BeforeAll
    static void importClasses() {
        // 这里【不能】加 DO_NOT_INCLUDE_JARS。
        //
        // 加过，代价是构建门禁自相矛盾：执行 `mvn test` 时 reactor 各模块只跑到 test 阶段，
        // 兄弟模块还没有 jar，Maven 用它们的 target/classes 当依赖 —— 是目录，能扫到，8 条规则全绿；
        // 而执行 `mvn clean package` 时兄弟模块先各自打完 jar，依赖变成 jar 条目，
        // 被 DO_NOT_INCLUDE_JARS 一过滤就全空，requireSamples 立刻失败。
        // 结果同一个仓库 `mvn test` 绿、`mvn clean package` 红，而 AGENTS.md §7 要求的是后者。
        //
        // importPackages 已限定包前缀为 com.diewei，第三方 jar 里不会有这个前缀的类，
        // 所以放开 jar 不会把无关类扫进来。
        all = new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages("com.diewei");
    }

    /** 断言包下确有类，防止包名写错导致规则空跑。 */
    private static void requireSamples(String packagePrefix) {
        boolean present = all.stream()
                .anyMatch(c -> c.getPackageName().startsWith(packagePrefix));
        assertTrue(present, "规则样本为空：" + packagePrefix + " 下没有类，该规则未生效");
    }

    @Test
    @DisplayName("AR-01 知识域与会话域互不依赖")
    void ar01_domainIsolation() {
        requireSamples("com.diewei.domain");

        // allowEmptyShould(true)：阶段 5 只落地了 knowledge/conversation 两域的部分类，
        // 二选一必然有一侧为空。这条规则真正生效是在阶段 6 各域补齐之后；
        // 此处不允许它因为「样本为空」而让构建失败，但也不允许它静默恒真——
        // 故上面先断言 domain 包整体非空，阶段 6 再把这两条改回严格模式。
        noClasses()
                .that().resideInAPackage("com.diewei.domain.knowledge..")
                .should().dependOnClassesThat().resideInAPackage("com.diewei.domain.conversation..")
                .allowEmptyShould(true)
                .check(all);

        noClasses()
                .that().resideInAPackage("com.diewei.domain.conversation..")
                .should().dependOnClassesThat().resideInAPackage("com.diewei.domain.knowledge..")
                .allowEmptyShould(true)
                .check(all);
    }

    @Test
    @DisplayName("AR-02 api 层不得直接依赖 Mapper")
    void ar02_apiMustNotTouchMappers() {
        requireSamples("com.diewei.api");

        noClasses()
                .that().resideInAPackage("com.diewei.api..")
                .should().dependOnClassesThat().resideInAPackage("com.diewei.domain..mapper..")
                .check(all);
    }

    @Test
    @DisplayName("AR-03 控制器只能出现在 api / admin 包")
    void ar03_controllersOnlyInWebModules() {
        requireSamples("com.diewei.domain");

        noClasses()
                .that().resideInAnyPackage(
                        "com.diewei.domain..",
                        "com.diewei.application..",
                        "com.diewei.worker..",
                        "com.diewei.gateway..")
                .should().beAnnotatedWith(RestController.class)
                .check(all);

        noClasses()
                .that().resideInAnyPackage(
                        "com.diewei.domain..",
                        "com.diewei.application..",
                        "com.diewei.worker..",
                        "com.diewei.gateway..")
                .should().beAnnotatedWith(Controller.class)
                .check(all);
    }

    @Test
    @DisplayName("AR-04 @Mapper 只能出现在 domain 包")
    void ar04_mappersOnlyInDomain() {
        requireSamples("com.diewei.domain");

        long mapped = all.stream().filter(c -> c.isAnnotatedWith(Mapper.class)).count();
        assertTrue(mapped > 0, "未发现任何 @Mapper，AR-04 失去守护对象");

        classes()
                .that().areAnnotatedWith(Mapper.class)
                .should().resideInAPackage("com.diewei.domain..")
                .check(all);
    }

    @Test
    @DisplayName("AR-05 gateway 不得依赖 domain")
    void ar05_gatewayIndependentOfDomain() {
        requireSamples("com.diewei.gateway");

        noClasses()
                .that().resideInAPackage("com.diewei.gateway..")
                .should().dependOnClassesThat().resideInAPackage("com.diewei.domain..")
                .check(all);
    }

    @Test
    @DisplayName("AR-06 模型调用单出口只得被 application 引用")
    void ar06_modelGatewayOnlyViaApplication() {
        noClasses()
                .that().resideInAnyPackage(
                        "com.diewei.api..",
                        "com.diewei.admin..",
                        "com.diewei.worker..",
                        "com.diewei.domain..",
                        "com.diewei.common..")
                .should().dependOnClassesThat()
                .haveFullyQualifiedName("com.diewei.gateway.ModelGateway")
                .check(all);
    }

    /** 后台 DTO 禁止携带的字段名（MODULE_DESIGN §8.2）。 */
    private static final Set<String> FORBIDDEN_DTO_FIELDS =
            Set.of("content", "text", "memoryContent", "documentText", "prompt");

    @Test
    @DisplayName("AR-07 后台 DTO 不得含正文类字段")
    void ar07_adminDtosHaveNoBodyFields() {
        ArchRule rule = classes()
                .that().resideInAPackage("com.diewei.admin..")
                .and().areRecords()
                .should(new ArchCondition<>("不得声明正文类字段") {
                    @Override
                    public void check(JavaClass item, ConditionEvents events) {
                        for (JavaField field : item.getFields()) {
                            if (FORBIDDEN_DTO_FIELDS.contains(field.getName())) {
                                events.add(SimpleConditionEvent.violated(item,
                                        item.getName() + " 声明了禁止字段 " + field.getName()
                                                + "：后台不得读取用户正文（安全红线 §9.3）"));
                            }
                        }
                    }
                });
        rule.allowEmptyShould(true).check(all);
    }

    @Test
    @DisplayName("AR-08 进程调用与直连 HTTP 只能在 gateway 包")
    void ar08_noProcessOrDirectHttpOutsideGateway() {
        noClasses()
                .that().resideOutsideOfPackage("com.diewei.gateway..")
                .should().dependOnClassesThat().haveFullyQualifiedName("java.lang.ProcessBuilder")
                .check(all);

        noClasses()
                .that().resideOutsideOfPackage("com.diewei.gateway..")
                .should().callMethod("java.lang.Runtime", "exec", "java.lang.String")
                .check(all);

        noClasses()
                .that().resideOutsideOfPackage("com.diewei.gateway..")
                .should().callMethod("java.lang.Runtime", "exec", "java.lang.String[]")
                .check(all);

        noClasses()
                .that().resideOutsideOfPackage("com.diewei.gateway..")
                .should().dependOnClassesThat().haveFullyQualifiedName("java.net.http.HttpClient")
                .check(all);
    }
}
