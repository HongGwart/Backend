# 장소 소개 데이터 적재

장소 소개 원본은 [`data/place-content/buildings.notion.json`](../data/place-content/buildings.notion.json)이다. [Notion 「건물별 상세 설명」](https://app.notion.com/p/3fe449db63b280ffb724e45ab359476b)의 2026-10-20 확인 자료를 보존한다. 이 파일을 추가하거나 애플리케이션을 시작하는 것만으로 운영 데이터에 문구를 적재하지 않는다. 실제 건물 노드(`SYMBOLIC`)와의 매핑을 검토한 뒤 전용 도구로 적재한다.

## 수록 범위와 미확정 자료

- 건물 23개의 코드, 이름, 주 출입구 원문, 운영시간 원문을 포함한다.
- 소개가 있는 건물은 19개다. Z1·Z2·Z3·Z4의 소개는 원본이 비어 있어 `null`이다.
- 모든 건물의 편의시설 칸이 비어 있다. `facilityInventoryComplete`는 전부 `false`이며 `facilities`는 빈 배열이다. 이는 시설이 없다는 뜻이 아니라 시설 자료가 아직 완성되지 않았다는 뜻이다.
- 원문의 표현과 띄어쓰기를 보존한다. 예를 들어 T동은 `제4공학관`, 소개는 `컴퓨터공학과, 산업데이터 공학과 전용 강의실 및 열람실`, 출입구는 `정문(3층), 후문(1층)`이다. Figma의 예시 문구를 원본 대신 적재하지 않는다.
- 사진, 동명 시설의 추정 매핑, 특별 호실의 임의 소개는 포함하지 않는다.

## 원본 형식

```json
{
  "sourceUrl": "https://app.notion.com/p/3fe449db63b280ffb724e45ab359476b",
  "sourceVersion": "2026-10-20",
  "buildings": [
    {
      "buildingCode": "T",
      "buildingName": "제4공학관",
      "introduction": "컴퓨터공학과, 산업데이터 공학과 전용 강의실 및 열람실",
      "mainEntranceText": "정문(3층), 후문(1층)",
      "operatingHoursText": "05:00 - 23:00",
      "facilityInventoryComplete": false
    }
  ],
  "facilities": []
}
```

`sourceVersion`은 이 저장소에서 관리하는 자료 버전이며 Notion의 페이지 revision ID가 아니다. 건물의 `sourceRecordKey`를 생략하면 `building:<buildingCode>`가 사용된다. 건물·시설 모두 소개의 `null` 또는 필드 생략은 기존 소개를 지우지 않는다. 기존 소개 삭제는 해당 레코드에 `clearIntroduction: true`를 명시한다. 삭제 플래그와 `null`이 아닌 소개값을 함께 지정하면 빈 문자열도 오류다.

`mainEntranceText`와 `operatingHoursText`도 `null` 또는 생략이면 기존 값을 보존하고 신규 프로필에서는 `null`로 둔다. `facilityInventoryComplete`를 생략하면 기존 값이 유지되고 신규 건물은 `false`가 된다. 원본에 명시된 `false`는 그대로 반영한다.

시설 추가·삭제 또는 시설의 노드·카테고리·교내 여부 변경, 노드 삭제·부모 변경 이후에는 검수가 완료된 모든 건물의 `facilityInventoryComplete`가 DB에서 `false`로 바뀐다. 부모 값이 실제로 바뀌지 않은 스냅샷 저장은 유지된다. 시설 목록을 다시 검수한 후 원본에 `true`를 명시하여 재적재해야 검증된 집계가 다시 제공된다. 이 무효화는 소개 문구를 삭제하지 않는다.

운영시간은 원문 문자열이다. 요일, 휴일, 학기 중 예외 등이 확인되지 않았으므로 이를 근거로 실시간 영업 상태를 만들지 않는다.

## 건물 매핑

[`bindings.example.json`](../data/place-content/bindings.example.json)의 모든 값은 `null`이다. 검증된 노드 ID로 바꾸기 전에는 적재할 수 없다. 대상 환경마다 ID가 다를 수 있으므로 건물 이름의 부분 일치나 코드의 추측으로 ID를 채우지 않는다.

```json
{
  "buildings": {
    "T": 123,
    "MH": 456
  }
}
```

위 숫자는 형식 설명용 가상 ID다. 값은 문자열이 아닌 양의 정수여야 한다. 실제 파일에는 원본에 있는 23개 건물 모두의 검증된 건물 노드(`SYMBOLIC`) ID를 넣는다. 매핑 파일에는 데이터베이스 접속 정보가 들어가지 않는다.

## 실행

아래 명령은 `Backend` 디렉터리에서 실행한다. JDK 21, Gradle 실행 환경, 대상 데이터베이스 접속 권한이 필요하다. 대상 DB에는 프로젝트의 V8 마이그레이션이 먼저 적용되어 있어야 한다. 가져오기 도구는 스키마 마이그레이션이나 애플리케이션 전체 기동을 수행하지 않고 Elasticsearch에도 접속하지 않는다.

접속 정보는 `CONTENT_IMPORT_JDBC_URL`, `CONTENT_IMPORT_DB_USER`, `CONTENT_IMPORT_DB_PASSWORD` 환경변수로 제공한다. 실제 값은 문서나 원본 JSON, 매핑 JSON에 넣지 않는다.

```sh
cp data/place-content/bindings.example.json /tmp/place-content-bindings.json
# /tmp/place-content-bindings.json의 null 값을 검증한 노드 ID로 수정한다.

scripts/import-place-content \
  --source data/place-content/buildings.notion.json \
  --bindings /tmp/place-content-bindings.json
```

기본 실행은 검증만 수행하는 dry-run이다. 모든 자료와 매핑이 검증된 뒤 같은 명령에 `--apply`를 추가한다.

```sh
scripts/import-place-content \
  --source data/place-content/buildings.notion.json \
  --bindings /tmp/place-content-bindings.json \
  --apply
```

`--apply`도 먼저 전체 입력을 검증한다. 오류가 남아 있으면 쓰지 않는다. 원본 건물과 노드를 새로 만들거나, 부모 관계를 자동 보정하거나, 검색 색인을 다시 만드는 명령은 아니다.

## 결과 확인

정상 실행 또는 도메인 검증 실패 시 도구는 다음 필드가 있는 JSON 보고서를 출력한다. 옵션·JSON·접속 환경 오류와 DB 실행 실패는 짧은 표준 오류 메시지로 구별한다.

| 필드 | 의미 |
| --- | --- |
| `valid` | 전체 입력 및 기존 데이터 검증 통과 여부 |
| `applied` | 실제 적재 수행 여부 |
| `inserts` | 신규 프로필 건수 |
| `updates` | 변경 프로필 건수 |
| `unchanged` | 기존 값과 같은 프로필 건수 |
| `errors` | 수정해야 할 검증 실패 목록 |
| `warnings` | 원본 공란 등 확인해야 할 자료 한계 |

`errors`와 `warnings`의 각 항목은 `{ record, code, message }`다. 프로세스 종료 코드는 다음과 같다.

| 종료 코드 | 의미 |
| --- | --- |
| `0` | 검증 성공. dry-run 성공도 포함하므로 실제 적재 여부는 `applied` 확인 |
| `1` | 도메인 검증 실패. JSON 보고서의 `errors` 확인 |
| `2` | 명령 옵션, JSON 형식, 필수 접속 환경변수 오류 |
| `3` | DB 접속·스키마·동시 변경 등 실행 오류. 부분 적재는 롤백됨 |

dry-run의 삽입·변경 수는 실행 시 예정된 건수다. 예제 매핑을 수정하지 않은 상태의 `null`은 `errors`로 보고되며 적재되지 않는다. 적용 후 같은 원본과 매핑으로 다시 dry-run하여 불필요한 변경이 없는지 확인하고, [장소 정보 API](PLACE_INFO_API.md)로 T동·다른 건물·일반 호실의 소개를 조회한다. 빈 소개와 미완성 시설 목록은 채워진 것처럼 취급하지 않는다.

## 특별 호실 자료 추가

특별 호실의 소개는 건물 소개와 별도로 시설 프로필에 저장한다. 현재 원본에는 실제 시설별 소개가 없으므로 임의 문구를 넣지 않았다. 시설 레코드를 추가할 때는 다음 정보를 먼저 확인한다.

- 원본 안에서 안정적으로 구별할 `sourceRecordKey`.
- 실제 `buildingCode`, 층, 대상 `targetNodeIds`, 시설 `category`.
- 해당 노드에 기존 시설 정보가 등록되어 있는지 여부.
- 시설 고유 소개와 출처. 운영시간이 별도로 확인된 경우 그 원문.

시설 레코드의 필드는 `sourceRecordKey`, `buildingCode`, `floor`, `targetNodeIds`, `category`, `introduction`, `operatingHoursText`다. `targetNodeIds`는 양의 정수 배열이며 각 노드에 교내 시설(`on_campus=true`)이 이미 등록되어 있어야 한다. 도구는 전체 부모 체인에서 확인한 건물이 매핑된 건물 하나뿐인지, 층과 시설 카테고리가 맞는지 검증한다. 건물 프로필도 이미 등록되어 있거나 같은 파일의 `buildings` 항목에 포함되어야 한다.

한 원본 시설이 여러 노드에 연결된 경우에는 기존과 정확히 같은 전체 대상 집합으로 재적재하며, 모든 대상의 최종 소개·운영시간이 같아야 한다. 대상 변경은 일반 문구 갱신으로 처리하지 않고 매핑을 별도로 검수한다. 소개를 명시적으로 삭제할 때만 `clearIntroduction`을 사용한다. 시설별 실제 노드 ID·소개가 확인되기 전에는 `facilities: []`를 유지한다. 동명 시설은 이름만으로 한 건에 합치지 않는다.
