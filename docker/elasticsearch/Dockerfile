# 커스텀 Elasticsearch 이미지 — 한국어 분석 플러그인 포함
#
# 왜 순정 이미지를 쓰지 않는가:
#   .claude/SEARCH.md §2의 인덱스 settings가 char_filter `icu_normalizer`(analysis-icu)와
#   tokenizer `nori_tokenizer`(analysis-nori)에 의존한다. 순정 elasticsearch:8.13.0에는
#   두 플러그인이 없어 인덱스 생성 자체가 실패하고 SearchIntegrationTest가 반드시 깨진다.
#   SEARCH.md §2 말미가 "커스텀 이미지 적용은 후속 과제"로 남긴 항목이 바로 이것이다.
#
# 이 이미지는 docker-compose(로컬 개발)와 Testcontainers(통합 테스트) 양쪽에서
# 동일하게 사용된다 — 색인 분석기가 두 환경에서 갈리면 테스트가 의미를 잃는다.
#
# ⚠️ 버전이 문서(8.13.0)와 다른 이유 — 스펙 내부 모순의 강제 해소:
#   .claude/*와 ralph-loop-plan.md는 "Spring Boot 4.0.6"과 "Elasticsearch 8.13.0"을 동시에
#   못박는데, 이 둘은 공존할 수 없다. Spring Boot 4.0.6 → spring-data-elasticsearch 6.0.5 →
#   elasticsearch-java 9.2.8이 강제되고, 9.x 클라이언트는 모든 요청에
#   `compatible-with=9` 미디어 타입 헤더를 실어 보낸다. 8.13.0 서버는 이를 거절한다
#   ([media_type_header_exception] Invalid media-type value on headers [Accept, Content-Type]).
#   cat API만이 아니라 색인·검색을 포함한 모든 호출이 실패하므로 우회가 불가능하다.
#   스택(Boot 4.0.6/Java 21)은 Mission이 못박은 전제라 움직일 수 없으므로 서버를 9.2.8로 올린다.
#   클라이언트와 정확히 같은 버전이며, SEARCH.md §2의 analyzer 설정은 9.x에서 그대로 동작한다
#   (nori·icu 플러그인 모두 9.x 제공). 검색 설계 자체에는 아무 변경이 없다.
FROM docker.elastic.co/elasticsearch/elasticsearch:9.2.8

RUN elasticsearch-plugin install --batch analysis-nori \
 && elasticsearch-plugin install --batch analysis-icu
