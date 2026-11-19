# 장소 사진 조회 API

#39의 사진 조회 계약이다. 사용자가 사진 전용 R2 버킷에 파일을 올린 뒤, DB에 **장소 UUID → 파일 키·표시 순서**를 등록한다. 서버는 등록된 키의 GET 서명 URL을 발급한다. 파일 업로드, 매핑 등록 HTTP API, 프런트 화면 수정은 포함하지 않는다. 이 문서는 코드 계약이며 배포 완료나 실제 사진 등록을 뜻하지 않는다.

## 조회

```http
GET /api/places/{placeId}/photos
GET /api/place-photos?placeIds={uuid1},{uuid2}
```

관리자 키 없이 호출한다. 성공 응답에는 `Cache-Control: no-store`가 포함된다. 조회 기준은 논리적 장소의 `placeId`이며 `nodeId`, 구형 `facilityId`, R2 파일 키를 대신 보내지 않는다. `PLACE_MODEL_ENABLED` 설정과 관계없이 저장된 장소를 조회한다.

단건 응답의 식별자·URL은 형식 예시다.

```json
{
  "placeId": "00000000-0000-0000-0000-000000000101",
  "photos": [
    {
      "url": "https://example.r2.cloudflarestorage.com/photos/buildings/example/01.jpg?X-Amz-Algorithm=AWS4-HMAC-SHA256&...",
      "expiresAt": "2026-11-19T03:15:00Z"
    }
  ]
}
```

| 필드 | 의미 |
| --- | --- |
| `placeId` | 요청한 장소 UUID |
| `photos` | `display_order` 오름차순 사진 목록. 미등록이면 `[]`이며 두 장으로 제한하지 않음 |
| `photos[].url` | 추가 인증 헤더 없이 GET으로 이미지를 받을 수 있는 서명 URL |
| `photos[].expiresAt` | URL의 만료 시각. SDK 서명 결과의 ISO 8601 UTC 문자열 |

첫 번째 사진을 목록·즐겨찾기의 대표 이미지로 사용한다. 사진 없는 시설에 건물 사진을 대신 반환하지 않는다. `ARCHIVED` 장소도 기존 장소 상세 API처럼 조회할 수 있다. 사진 조회는 노드·출입구 수나 변경에 영향을 받지 않는다.

일괄 조회는 다음 형태다.

```json
{
  "items": [
    {
      "placeId": "00000000-0000-0000-0000-000000000101",
      "photos": []
    }
  ],
  "missingPlaceIds": ["00000000-0000-0000-0000-000000000999"]
}
```

`placeIds`는 쉼표로 구분한 1~100개 UUID이며 제한은 중복 제거 전 입력 개수에 적용한다. 중복 ID는 첫 등장 순서로 한 번만 처리한다. `items`와 `missingPlaceIds`는 각각 최초 입력 순서를 유지한다. 사진 없는 **존재하는 장소**는 `items` 안에 `photos: []`로 들어간다. 모두 없는 ID도 HTTP 200과 빈 `items`를 반환한다. 키가 미등록된 사진이나 다른 버킷을 요청하는 기능은 없다.

| HTTP | `error.code` | 조건 |
| --- | --- | --- |
| 400 | `INVALID_PARAMETER` | 잘못된 UUID, 누락·빈 배치 입력, 빈 항목, 100개 초과 |
| 404 | `PLACE_NOT_FOUND` | 단건의 장소 UUID가 존재하지 않음 |
| 500 | `STORAGE_PRESIGN_FAILED` | 등록된 사진의 URL 서명 실패 |

오류 본문은 기존 `{"error":{"code":"…","message":"…"}}` 형식이다. 서명 하나가 실패하면 부분 URL 목록 대신 요청 전체가 오류로 반환된다.

서명은 로컬에서 생성하며 R2의 파일 존재 여부를 확인하지 않는다. URL 발급 성공은 실제 파일 존재를 보장하지 않는다. 등록 키가 틀렸거나 파일이 삭제되었다면 이미지 GET이 실패하므로 R2의 실제 키와 DB 매핑을 확인한다. 서명 URL은 응답에서만 사용하고 DB나 즐겨찾기에 저장하지 않는다.

## R2 설정

GDG Hongik Server의 AWS SDK v2 `S3Presigner` 구현을 참고한다. R2 S3 API endpoint, region `auto`, path-style 주소를 사용하며 GET URL에 추가 헤더가 필요하지 않도록 구성한다. URL의 기본 유효기간은 15분이다.

| 환경변수 | 값 |
| --- | --- |
| `R2_ENDPOINT` | R2 S3 API endpoint. 예: `https://<ACCOUNT_ID>.r2.cloudflarestorage.com` |
| `R2_BUCKET` | 공개해도 되는 사진만 저장하는 홍그와트 전용 버킷 이름 |
| `R2_ACCESS_KEY_ID` | 해당 버킷을 읽을 수 있는 자격증명 ID |
| `R2_SECRET_ACCESS_KEY` | 해당 자격증명의 secret |
| `R2_DOWNLOAD_URL_TTL` | Spring `Duration` 형식. 기본 `15m`, 1초~7일의 정수 초 |

dev/prod 배포 전에 서버 `.env`에 실제 설정을 넣는다. 기존 Compose의 `env_file`을 사용한다. local은 환경변수로 덮어쓸 수 있는 더미 기본값을, test는 고정 더미 설정을 사용한다. 더미 endpoint의 URL은 실제 사진 조회용이 아니며 자동 테스트는 R2 네트워크 접속 없이 서명과 계약을 검증한다. `.env.example`에는 변수 이름과 예시만 둔다.

## 수동 사진 등록

`place_photo`는 다음 값만 저장한다.

| 열 | 제약 |
| --- | --- |
| `place_id` | `place.id`를 참조하는 UUID |
| `display_order` | 0 이상의 정수. 같은 장소에서 중복 불가 |
| `object_key` | 공백뿐인 값 불가. 같은 장소에서 같은 키 중복 불가 |

번호가 연속일 필요는 없지만 작은 값이 먼저 표시된다. 키는 버킷 이름이나 전체 URL 없이 **R2에 저장된 원문**을 사용한다. 예를 들어 `buildings/R/정문 사진.jpg`의 공백·한글·대소문자·`+`·`%`를 바꾸거나 미리 URL 인코딩하지 않는다. URL 인코딩은 SDK가 처리한다. 이미지 파일에는 적절한 `Content-Type`을 설정해 업로드한다.

아래 예시는 대상 환경의 DB에 연결한 `psql` 세션에서 실행한다. `\prompt`로 값을 받아 SQL 문자열 리터럴로 인용하므로 작은따옴표가 포함된 키도 직접 SQL에 붙이지 않는다. 문서 작성 과정에서 실제 DB나 R2 파일을 변경하지 않았다.

### 1. 장소 UUID 확인

건물 코드는 프로필의 정규 코드(`R`, `T` 등)로 조회한다.

```sql
\set ON_ERROR_STOP on
\prompt '건물 코드: ' photo_building_code
SELECT p.id AS place_id, bp.building_code, bp.building_name, p.status
FROM building_profile bp
JOIN place p ON p.id = bp.place_id
WHERE bp.building_code = :'photo_building_code';
```

시설은 표시명과 함께 건물·층·호실·교내 여부를 확인한 뒤 해당 UUID를 선택한다. 이름만으로 여러 후보 중 하나를 자동 선택하지 않는다.

```sql
\prompt '시설 표시명: ' photo_facility_name
SELECT p.id AS place_id, p.display_name, f.category, f.on_campus,
       bp.building_code, p.floor, p.room_number, p.status
FROM place p
JOIN place_facility_profile f ON f.place_id = p.id
LEFT JOIN building_profile bp ON bp.place_id = p.building_place_id
WHERE p.display_name = :'photo_facility_name'
ORDER BY bp.building_code NULLS LAST, p.floor_order NULLS LAST, p.id;
```

건물 프로필에 `place_id`가 없거나 시설을 특정할 수 없으면 사진을 등록하기 전에 기존 장소 연결을 확인한다. 프런트의 `hongdae-1` 같은 더미 ID로 장소를 생성하지 않는다.

### 2. 업로드한 사진 등록·전체 교체

대상 UUID와 R2에 업로드한 두 파일 키를 입력한다. 한 장이면 두 번째 `VALUES` 행을 제거하고, 더 많으면 순서를 달리해 행을 추가한다. 이 예시는 **선택한 장소의 기존 사진 목록 전체를 교체**하며 다른 장소의 사진은 유지한다.

```sql
\set ON_ERROR_STOP on
\prompt '대상 placeId: ' photo_place_id
\prompt '첫 번째 R2 object key: ' photo_key_1
\prompt '두 번째 R2 object key: ' photo_key_2

BEGIN;
SELECT id, display_name, kind, status
FROM place WHERE id = :'photo_place_id'::uuid FOR UPDATE;

DELETE FROM place_photo WHERE place_id = :'photo_place_id'::uuid;
INSERT INTO place_photo (place_id, display_order, object_key) VALUES
  (:'photo_place_id'::uuid, 0, :'photo_key_1'),
  (:'photo_place_id'::uuid, 1, :'photo_key_2');

SELECT place_id, display_order, object_key
FROM place_photo WHERE place_id = :'photo_place_id'::uuid
ORDER BY display_order;
COMMIT;
```

트랜잭션이 오류로 중단되면 `ROLLBACK;` 후 값을 수정해 다시 실행한다. FK·유일 제약을 만족하지 않는 교체는 이전 사진 목록을 부분 삭제한 상태로 커밋하지 않는다. 등록 순서를 바꿀 때도 이 전체 교체 절차를 사용하면 순서 유일 제약과 충돌하지 않는다.

### 3. 매핑 삭제

해당 장소의 사진 등록만 제거한다. R2 파일은 삭제하지 않는다.

```sql
\set ON_ERROR_STOP on
\prompt '사진 매핑을 지울 placeId: ' photo_place_id
BEGIN;
SELECT id, display_name FROM place WHERE id = :'photo_place_id'::uuid FOR UPDATE;
DELETE FROM place_photo WHERE place_id = :'photo_place_id'::uuid;
SELECT place_id, display_order, object_key
FROM place_photo WHERE place_id = :'photo_place_id'::uuid;
COMMIT;
```

### 4. API와 이미지 확인

위에서 확인한 실제 UUID로 `GET /api/places/{placeId}/photos`를 호출한다. `photos`의 개수·순서와 `expiresAt`을 확인한 뒤 각 `url`을 그대로 GET하여 사진을 확인한다. 미등록으로 바꿨다면 `photos: []`여야 한다. 만료 후에는 사진 API에서 새 URL을 받는다. R2에서 같은 키의 내용을 덮어쓰는 대신 새 키로 교체하면 기기의 이미지 캐시와 이전 파일을 구분하기 쉽다.

프런트의 화면별 연결과 갱신 규칙은 [사진 API 프런트엔드 인계](PLACE_PHOTO_FRONTEND_HANDOFF.md)를 참고한다.
