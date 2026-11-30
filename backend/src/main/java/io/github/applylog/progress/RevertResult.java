package io.github.applylog.progress;

/**
 * 되돌리기 결과 (BR-PRG-09).
 * @param deleteSuggested 직전 이력이 없어 되돌리지 못했으니 지원 삭제를 안내해야 하면 true
 */
public record RevertResult(Application application, boolean deleteSuggested) {
}
