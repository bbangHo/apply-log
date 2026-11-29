package io.github.applylog.progress;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Assume;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.Size;

// DB를 쓰는 속성 테스트라 시도 횟수를 줄인다.
class ApplicationPropertiesTest {

	sealed interface Op {
	}

	record Change(ProgressChange to) implements Op {
	}

	record Mail(MailCategory category, Integer round) implements Op {
	}

	record Revert(int pick, RevertChoice choice) implements Op {
	}

	@Provide
	Arbitrary<Progress> progress() {
		return Combinators.combine(Arbitraries.of(Stage.class), Arbitraries.integers().between(1, 4),
				Arbitraries.of(Outcome.class)).as(Progress::new);
	}

	@Provide
	Arbitrary<Op> op() {
		Arbitrary<Op> change = Combinators.combine(Arbitraries.of(Stage.class), Arbitraries.integers().between(1, 4),
				Arbitraries.of(Outcome.class).injectNull(0.3)).as((st, r, o) -> (Op) new Change(new ProgressChange(st, r, o)));
		Arbitrary<Op> mail = Combinators.combine(Arbitraries.of(MailCategory.class),
				Arbitraries.integers().between(1, 4).injectNull(0.5)).as(Mail::new);
		Arbitrary<Op> revert = Combinators.combine(Arbitraries.integers().between(0, 20),
				Arbitraries.of(RevertChoice.class).injectNull(0.3)).as(Revert::new);
		return Arbitraries.frequencyOf(net.jqwik.api.Tuple.of(2, change), net.jqwik.api.Tuple.of(4, mail),
				net.jqwik.api.Tuple.of(3, revert));
	}

	// I4 (docs/규칙.md:113): 지원의 현재 단계·차수·결과는 되돌리지 않은 마지막 단계 이력과 같다.
	@Property(tries = 40)
	void I4_현재_값은_되돌리지_않은_마지막_이력과_같다(@ForAll Stage start, @ForAll @Size(max = 15) List<@net.jqwik.api.From("op") Op> ops) {
		Assume.that(TestDb.dockerAvailable());
		ApplicationService service = new ApplicationService(TestDb.jdbc());
		long user = TestDb.newUser();
		long app = service.register(user, new NewApplication("회사", null, null, null, start)).id();
		assertI4(service, user, app);

		for (Op op : ops) {
			try {
				switch (op) {
					case Change c -> service.changeProgress(user, app, c.to());
					case Mail m -> service.applyMail(user, app, TestDb.newMailEvent(user), m.category(), m.round());
					case Revert r -> {
						List<StageChange> h = service.stageChanges(user, app);
						service.revert(user, h.get(r.pick() % h.size()).id(), r.choice());
					}
				}
			}
			catch (IllegalArgumentException | IllegalStateException rejected) {
				// 규칙상 거부된 요청(수동 이력 되돌리기, 선택지 없음 등)은 아무것도 바꾸지 않아야 한다. 아래에서 같이 검사한다.
			}
			assertI4(service, user, app);
		}
	}

	private static void assertI4(ApplicationService service, long user, long app) {
		Progress current = service.list(user).stream().filter(a -> a.id() == app).findFirst().orElseThrow().progress();
		List<StageChange> live = service.stageChanges(user, app).stream().filter(c -> c.revertedAt() == null).toList();
		assertThat(live).isNotEmpty();
		assertThat(current).isEqualTo(live.get(live.size() - 1).progress());
	}

	// I5 (docs/규칙.md:114): 한 사용자로 조회한 결과에는 다른 사용자의 데이터가 없다. BR-USR-01 (docs/규칙.md:20)
	@Property(tries = 30)
	void I5_다른_사용자의_데이터는_보이지_않는다(@ForAll @Size(min = 1, max = 8) List<@net.jqwik.api.From("owner") Integer> owners,
			@ForAll("progress") Progress change) {
		Assume.that(TestDb.dockerAvailable());
		ApplicationService service = new ApplicationService(TestDb.jdbc());
		long[] users = { TestDb.newUser(), TestDb.newUser() };
		Map<Integer, List<Long>> created = new HashMap<>(Map.of(0, new ArrayList<>(), 1, new ArrayList<>()));
		for (int owner : owners) {
			// 두 사용자가 같은 회사 이름을 써도 섞이지 않아야 한다
			long id = service.register(users[owner], new NewApplication("같은 회사", null, null, null, null)).id();
			service.changeProgress(users[owner], id, new ProgressChange(change.stage(), change.round(), change.outcome()));
			created.get(owner).add(id);
		}

		for (int me = 0; me < 2; me++) {
			int other = 1 - me;
			assertThat(service.list(users[me])).extracting(Application::id)
				.containsExactlyInAnyOrderElementsOf(created.get(me));
			for (long theirs : created.get(other)) {
				long myUser = users[me];
				assertThatThrownBy(() -> service.stageChanges(myUser, theirs)).isInstanceOf(NoSuchElementException.class);
			}
		}
	}

	@Provide
	Arbitrary<Integer> owner() {
		return Arbitraries.integers().between(0, 1);
	}

}
