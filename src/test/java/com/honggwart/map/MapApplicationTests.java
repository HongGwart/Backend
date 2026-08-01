package com.honggwart.map;

import org.junit.jupiter.api.Test;

import com.honggwart.map.support.IntegrationTestSupport;

/**
 * 컨텍스트 기동 스모크 테스트.
 *
 * <p>Testcontainers 베이스를 상속한다 — 로컬 docker-compose가 떠 있어야만 통과하던
 * 외부 상태 의존을 없애기 위함이다.
 */
class MapApplicationTests extends IntegrationTestSupport {

	@Test
	void contextLoads() {
	}

}
