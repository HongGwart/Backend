package com.honggwart.map.global.config;

import java.time.Clock;
import java.time.ZoneId;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 서비스 기준 시계. 엘리베이터 혼잡 판정처럼 캠퍼스 시간표에 맞춘 규칙이 쓴다.
 *
 * <p>시간대를 {@code Asia/Seoul}로 고정한다. 컨테이너는 {@code TZ}를 설정하지만, 테스트나 로컬
 * 실행 환경의 시간대가 달라도 판정이 바뀌지 않게 하기 위해서다.
 */
@Configuration
public class TimeConfig {

    @Bean
    public Clock clock() {
        return Clock.system(ZoneId.of("Asia/Seoul"));
    }
}
