package com.citywalk.user;

import com.citywalk.platform.common.arch.ModuleArchRules;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/**
 * 模块边界测试(docs/07 §3.2):拆分触发条件到了(ADR-0001)沿包边界切割即可,
 * 规则由 ArchUnit 在每次提交时强制。
 */
@AnalyzeClasses(packages = "com.citywalk.user")
class UserModuleArchTest {

    @ArchTest
    static final ArchRule domainNotDependOnWebOrMapper = ModuleArchRules.DOMAIN_NOT_DEPEND_ON_WEB_OR_MAPPER;

    @ArchTest
    static final ArchRule webNotAccessMapper = ModuleArchRules.WEB_NOT_ACCESS_MAPPER;

    @ArchTest
    static final ArchRule serviceNotDependOnWeb = ModuleArchRules.SERVICE_NOT_DEPEND_ON_WEB;
}
