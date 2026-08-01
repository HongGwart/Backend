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
FROM docker.elastic.co/elasticsearch/elasticsearch:8.13.0

RUN elasticsearch-plugin install --batch analysis-nori \
 && elasticsearch-plugin install --batch analysis-icu
