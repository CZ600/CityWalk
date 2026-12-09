package com.citywalk.platform.common.arch;

import com.tngtech.archunit.lang.ArchRule;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

/**
 * 模块内分层规则(docs/07 §3.2),各模块的 ArchUnit 测试复用。
 * 目的:模块边界是未来拆微服务的切割线,纪律从第一天开始(ADR-0001)。
 */
public final class ModuleArchRules {

    private ModuleArchRules() {
    }

    /** domain 不得反向依赖 web / mapper(保持领域核心可独立测试) */
    public static final ArchRule DOMAIN_NOT_DEPEND_ON_WEB_OR_MAPPER =
            noClasses().that().resideInAPackage("..domain..")
                    .should().dependOnClassesThat()
                    .resideInAnyPackage("..web..", "..mapper..");

    /** web 层不得直接访问 mapper,必须经过 service */
    public static final ArchRule WEB_NOT_ACCESS_MAPPER =
            noClasses().that().resideInAPackage("..web..")
                    .should().dependOnClassesThat().resideInAPackage("..mapper..");

    /** service 不得依赖 web 层 */
    public static final ArchRule SERVICE_NOT_DEPEND_ON_WEB =
            noClasses().that().resideInAPackage("..service..")
                    .should().dependOnClassesThat().resideInAnyPackage("..web..");
}
