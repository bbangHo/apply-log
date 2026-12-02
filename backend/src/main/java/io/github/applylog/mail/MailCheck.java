package io.github.applylog.mail;

/**
 * 메일함 연결 확인 결과 (BR-SET-01).
 * @param configured .env에 주소·앱 비밀번호·라벨이 다 있다
 * @param detail 화면에 그대로 보여 줄 문장. 실패면 고칠 .env 항목 이름을 넣는다
 */
public record MailCheck(boolean configured, boolean ok, String detail) {
}
