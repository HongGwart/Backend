# 검수한 장소 매핑의 진단·전환

이 절차는 Backend의 관리자 API로 검수한 기존 노드를 장소에 연결한다. 노드·간선·좌표를 만들거나 이동하지 않는다. 후보 그룹은 검수 자료이며 이름이나 호실번호만으로 자동 병합하지 않는다. 460개 복수 문 후보에 대한 실제 도면 검수는 코드 구현과 별개의 운영 작업이다.

## 실행 조건

- V9 이상 스키마와 장소 호환 서비스가 먼저 배포되어 있어야 한다. 이 도구는 Flyway를 실행하지 않는다.
- 새 장소 검색·경로 읽기는 `PLACE_MODEL_ENABLED=false` 상태에서 준비한다.
- 요청 대상 환경을 먼저 확인하고 DB 백업, 진단 JSON, 검수 manifest, 응답을 보관한다. 다른 환경의 숫자 ID를 복사하지 않는다.
- 모든 API는 기존 관리자 인증 헤더 `X-Honggwart-Admin-Key`를 요구한다. 키를 manifest나 검수 문서에 기록하지 않는다.
- preview/apply는 검수 중인 원본의 동시 변경을 막기 위해 관련 테이블을 짧게 잠근다. 편집자가 없는 전환 시간에 실행한다. 제한 시간은 120초다.

## 1. 읽기 전용 진단

`GET /api/admin/places/migration/diagnostics`

주요 응답 필드:

| 필드 | 의미 |
| --- | --- |
| `schemaVersion` | manifest 형식 버전, 현재 `1` |
| `baselineFingerprint` | 현재 노드·간선·별칭·레이어·시설·소개·장소 관계의 SHA-256 |
| `counts`, `layerRevisions` | 테이블 건수와 현재 레이어 revision |
| `roomCandidates` | 건물 부모·층 표기·호실번호로 만든 후보. 실제 노드·이름·층 순서·레이어·현재 장소 ID 포함 |
| `unmappedSearchNodes` | 아직 장소에 연결되지 않은 검색 가능 비구조 노드 |
| `invalidMemberships` | 역할, 물리 타입, 호실/건물/층 소속의 불일치 |
| `pendingReview` | 복수 노드가 아직 하나의 ROOM/FACILITY 장소로 검수·연결되지 않은 후보 |
| `mappingReadyForActivation` | 위 미매핑·불일치·보류 목록이 모두 비었는지 여부. 검색/그래프 활성화 완료를 뜻하지 않음 |

fingerprint에는 감사 시각과 revision, `map_layer_location`, `floor_plan_corners`도 포함한다. 이미지 바이너리는 제외하지만 이미지의 `content_hash`와 배치 메타데이터는 포함한다. 전환 실행 이력과 검색 재시도 큐는 원본 fingerprint에서 제외한다.

도면이나 기존 편집 자료로 각 문을 검수한다. `floor`가 같은데 `floor_orders`가 다르거나 여러 레이어에 걸쳐 있으면 자동 확정하지 않는다. 건물의 외부 출입구와 내부 호실 문은 서로 다른 역할로 지정한다. 미검수 후보를 같은 장소로 합치지 않는다.

## 2. manifest 작성

```json
{
  "manifestId": "11111111-1111-4111-8111-111111111111",
  "schemaVersion": 1,
  "baselineFingerprint": "<진단 응답의 64자리 소문자 SHA-256>",
  "layerRevisions": { "10": 0 },
  "reviewEvidence": {
    "33333333-3333-4333-8333-333333333333": "검수한 도면 버전/자료 위치와 두 문이 같은 방임을 확인한 근거"
  },
  "changes": {
    "places": [
      {
        "id": "22222222-2222-4222-8222-222222222222",
        "expectedVersion": null,
        "kind": "BUILDING",
        "displayName": "T동",
        "buildingPlaceId": null,
        "floor": null,
        "floorOrder": null,
        "roomNumber": null,
        "searchable": true,
        "status": "ACTIVE",
        "members": [
          { "nodeId": 100, "editorId": null, "role": "BUILDING_ANCHOR", "primary": true }
        ],
        "aliases": ["공학관"],
        "facility": null
      },
      {
        "id": "33333333-3333-4333-8333-333333333333",
        "expectedVersion": null,
        "kind": "ROOM",
        "displayName": "T501",
        "buildingPlaceId": "22222222-2222-4222-8222-222222222222",
        "floor": "5",
        "floorOrder": 5,
        "roomNumber": "501",
        "searchable": true,
        "status": "ACTIVE",
        "members": [
          { "nodeId": 101, "editorId": null, "role": "ROOM_DOOR", "primary": true },
          { "nodeId": 102, "editorId": null, "role": "ROOM_DOOR", "primary": false }
        ],
        "aliases": [],
        "facility": null
      }
    ]
  }
}
```

위 숫자와 UUID는 형식 설명용이며 실제 서비스 입력이 아니다. 실제 장소 UUID는 검수 시 한 번 정하고 재실행할 때 유지한다.

- 기존 장소 수정은 그 장소의 현재 `expectedVersion`을 보낸다. 신규 장소는 `null`이다.
- 변경 목록에 들어간 장소의 문·별칭 목록은 전체 교체다. 문을 다른 장소에서 가져오면 이전 장소도 명시적으로 변경해야 한다.
- 관련 레이어의 현재 revision을 모두 포함한다.
- 기존 노드의 양수 `nodeId`만 허용한다. 신규 노드나 임시 `editorId`는 허용하지 않는다.
- 접근점이 두 개 이상인 장소는 그 UUID에 대한 `reviewEvidence`가 필수다.
- `facility`는 `null`로 둔다. 이 전환 도구는 콘텐츠 편집 도구가 아니며 기존 시설 소개·출처를 장소 콘텐츠로 이관한다. 원문이 서로 다른 시설을 합치면 충돌로 거부한다.
- 한 요청의 장소 수 제한은 관리자 장소 변경 API와 같다. 큰 전환은 검수한 묶음별 manifest로 나누고, 각 적용 후 다시 진단하여 다음 baseline/revision을 확정한다. 묶음 내부는 모두 적용되거나 모두 롤백된다.

## 3. 미리보기와 적용

`POST /api/admin/places/migration/preview`에 manifest를 보낸다. 실제 명령·DB 제약을 모두 실행한 뒤 트랜잭션을 롤백한다. `outcome: "PREVIEW"`이고 장소/연결/프로필/레이어 revision 변경은 남지 않는다. 커밋 후 검색·그래프 이벤트도 실행하지 않는다. PostgreSQL 감사용 sequence 값은 롤백 시에도 소비될 수 있다.

미리보기의 `diagnostics`와 `afterFingerprint`는 시뮬레이션 상태다. 다음 적용에는 **같은 원본 manifest와 원래 `baselineFingerprint`**를 보낸다. 미리보기의 `afterFingerprint`를 baseline으로 복사하지 않는다.

결과를 확인한 뒤 `POST /api/admin/places/migration/apply`에 같은 manifest를 보낸다.

| outcome/오류 | 처리 |
| --- | --- |
| `APPLIED` | 전체 트랜잭션 적용 및 `place_mapping_run` 기록 완료 |
| `ALREADY_APPLIED` | 동일 manifestId와 동일 정규화 payload의 재실행. 버전·콘텐츠·이벤트 변경 없음 |
| 409 `PLACE_CONFLICT` | baseline 변화, manifestId를 다른 내용에 재사용, 역할/소속 충돌. 다시 진단·검수 |
| 409 `LAYER_CONFLICT` | 관련 레이어 revision 누락 또는 변경 |
| 400 `INVALID_PARAMETER` | 형식, 노드 ID, 검수 근거 등 누락 |

응답을 받지 못했으면 새 manifestId를 만들기 전에 동일 요청을 재전송한다. 동일 UUID에 다른 내용을 제출하면 거부한다. 이미 적용한 manifest의 재실행은 현재 baseline이 바뀌었더라도 무변경으로 확인된다.

전환은 원본 노드·간선·노드 별칭과 기존 소개·출처를 전후 대조한다. 건물 프로필의 `place_id` 연결과 시설 목록 검수 상태 무효화, 프로필 version/수정 시각은 의도된 변경이다.

## 4. 재색인·그래프와 활성화

1. 적용 후 다시 진단한다. 활성화할 검수 범위의 미매핑 검색 대상과 잘못된 관계를 해소한다. 남은 복수 문 보류는 기록하고 #21 전체 완료로 보고하지 않는다.
2. `POST /api/admin/index/places/reindex`로 장소 인덱스를 별도로 재생성하고 장소당 한 문서, `limit`, 등록된 별칭 검색, 대표 ID를 확인한다. 이 API는 플래그가 꺼져 있어도 사용할 수 있다. 구형 노드 인덱스를 보존한다.
3. 쓰기 제한 구간에서 마지막 변경분을 반영한다. 모든 서버 인스턴스에 `PLACE_MODEL_ENABLED=true` 설정과 동일 장소 데이터를 적용하고 그래프 적재를 확인한다. 새 인덱스와 기능 플래그 전환은 같은 전환 절차로 조정한다.
4. `POST /api/admin/graph/reload`와 `GET /api/admin/graph/status`로 적재 세대·성공 시각·`retryPending=false`를 확인한다. 단일 서버의 성공만으로 다중 서버 전체 완료를 판단하지 않는다.
5. T501 같은 검수된 두 문, 다른 건물의 같은 호수, 단일 문, 출입구 없는 동일 건물, 양쪽 다중 문 경로, 거리 0 엘리베이터, 기존 소개와 v2 편집 보존을 확인한다.
6. 활성화 후 실패하면 새 스키마를 이해하는 호환 서비스에서 기능 플래그와 검색 읽기 대상을 이전 경로로 되돌린다. 즉시 구형 바이너리로 내리거나 새 매핑을 임의로 삭제하지 않는다. 원본 노드 ID와 기존 인덱스를 보존한다.

`mappingReadyForActivation=true`는 데이터 진단 통과일 뿐이다. 재색인·모든 인스턴스 그래프 적재·API 회귀를 완료한 증거를 별도로 기록해야 한다. Z3/Z4 건물 노드와 특별 호실 소개 원문 확보는 해당 후속 작업으로 남긴다.
