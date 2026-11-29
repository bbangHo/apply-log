package io.github.applylog;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

// 모듈 의존 방향 (docs/MVP-범위.md "모듈")
// 지금은 progress·mail·posting·llm 패키지가 비어 있다. 빈 패키지에서 ArchUnit은 기본으로 실패하므로
// allowEmptyShould(true)로 통과시킨다. 클래스가 생기면 규칙이 그대로 적용된다.
@AnalyzeClasses(packages = "io.github.applylog", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

	private static final String BASE = "io.github.applylog.";

	@ArchTest
	static final ArchRule progressDependsOnNoModule = rule("progress", "mail", "posting", "llm", "web");

	@ArchTest
	static final ArchRule llmDependsOnNoModule = rule("llm", "progress", "mail", "posting", "web");

	@ArchTest
	static final ArchRule mailDependsOnlyOnProgressAndLlm = rule("mail", "posting", "web");

	@ArchTest
	static final ArchRule postingDependsOnlyOnProgressAndLlm = rule("posting", "mail", "web");

	@ArchTest
	static final ArchRule noModuleDependsOnWeb = noClasses().that()
		.resideInAnyPackage(pkg("progress"), pkg("mail"), pkg("posting"), pkg("llm"))
		.should().dependOnClassesThat().resideInAPackage(pkg("web"))
		.allowEmptyShould(true);

	private static ArchRule rule(String module, String... forbidden) {
		String[] targets = new String[forbidden.length];
		for (int i = 0; i < forbidden.length; i++) {
			targets[i] = pkg(forbidden[i]);
		}
		return noClasses().that().resideInAPackage(pkg(module))
			.should().dependOnClassesThat().resideInAnyPackage(targets)
			.allowEmptyShould(true);
	}

	private static String pkg(String module) {
		return BASE + module + "..";
	}

}
