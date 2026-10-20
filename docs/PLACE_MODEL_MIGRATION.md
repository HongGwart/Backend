# 검수한 장소 매핑의 진단·전환

이 절차는 Backend의 관리자 API로 검수한 기존 노드를 장소에 연결한다. 노드·간선·좌표를 만들거나 이동하지 않는다. 후보 그룹은 검수 자료이며 이름이나 호실번호만으로 자동 병합하지 않는다. 460개 복수 문 후보에 대한 실제 도면 검수는 코드 구현과 별개의 운영 작업이다.

## 실행 조건

- V9 이상 스키마와 장소 호환 서비스가 먼저 배포되어 있어야 한다. 이 도구는 Flyway를 실행하지 않는다.
- 서로 다른 층의 문을 한 ROOM으로 묶으려면 V10 이상이 필요하다. [복층 호실의 DB 모델·전환 절차](MULTIFLOOR_ROOMS.md)를 함께 확인한다.
- 새 장소 검색·경로 읽기는 `PLACE_MODEL_ENABLED=false` 상태에서 준비한다.
- 확정한 장소 범위부터 활성화할 수 있다. 미확정 노드는 장소 UUID를 추정해 만들지 않고 기존 노드 검색으로 보존하며, 보류 목록과 검색 보존 검증을 함께 남긴다.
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
| `crossFloorRoomCandidates` | 같은 건물·번호가 서로 다른 `(floor, floorOrder)`에 등장하는 참고 후보. `node_ids`, `floors`, `floor_orders`, `layer_ids`, `place_ids`, `mapped_as_one_room` 포함. 물리적으로 같은 방이라는 판정은 아님 |
| `unmappedSearchNodes` | 아직 장소에 연결되지 않은 검색 가능 비구조 노드 |
| `invalidMemberships` | 역할, 물리 타입, 호실/건물/층 소속의 불일치. V10부터 ROOM의 대표 층 일치는 대표 문에 적용하며, 같은 ROOM·층 표기의 순서 충돌도 검출 |
| `pendingReview` | 같은 건물·층·호실번호의 복수 노드가 하나의 ROOM/FACILITY로 연결되지 않은 후보. 실제 별개 방으로 확인해 여러 ROOM에 연결한 그룹도 포함 |
| `mappingReadyForActivation` | 위 미매핑·불일치·후보 목록이 모두 비었는지 여부. 자동 활성화 차단 장치나 검색/그래프 활성화 완료 표시가 아님 |

fingerprint에는 감사 시각과 revision, `map_layer_location`, `floor_plan_corners`도 포함한다. 이미지 바이너리는 제외하지만 이미지의 `content_hash`와 배치 메타데이터는 포함한다. 전환 실행 이력과 검색 재시도 큐는 원본 fingerprint에서 제외한다.

`crossFloorRoomCandidates`는 별도 참고 목록으로, 기존 `pendingReview` 및 `mappingReadyForActivation` 판정에 자동 포함하지 않는다. `mapped_as_one_room=true`는 모든 후보 노드가 이미 같은 ROOM으로 연결되어 있다는 뜻이다. 서로 다른 층의 번호가 같더라도 검수 결과 별개 방이면 각 장소를 유지한다.

도면이나 기존 편집 자료로 각 문을 검수한다. `floor`가 같은데 `floor_orders`가 다르거나 여러 레이어에 걸쳐 있으면 자동 확정하지 않는다. 건물의 외부 출입구와 내부 호실 문은 서로 다른 역할로 지정한다. 미검수 후보를 같은 장소로 합치지 않는다.

현행 진단은 같은 후보에 장소 UUID가 둘 이상이면 `needs_review=true`로 계산한다. 2026-10-20 추가 검수에서 동일 호수의 별개 공간으로 확인한 14개 후보 그룹도 각각 독립 ROOM으로 매핑하면 `pendingReview`에 남는다. 이 경우 검수 근거와 실제 문 분할을 대조하여 **검수된 별개 장소**와 **소속을 확인하지 못한 보류 노드**를 구분해 기록한다. 진단을 비우기 위해 별개 방을 합치지 않는다.

`mappingReadyForActivation=false`여도 검수된 범위의 기능을 활성화할 수 있지만, `invalidMemberships=[]`, 확정 매핑의 증거, 미확정 검색 대상의 보존, 재색인·그래프·API 검증이 필요하다. 미확정 데이터가 해결됐다는 뜻은 아니며 #21 전체 완료와도 구분한다. 검색 가능한 미매핑 노드는 활성화 후에도 원래 `nodeId`와 `placeId=null`로 검색된다.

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

1. 적용 후 다시 진단한다. `invalidMemberships`가 비었는지 확인하고, 확정한 병합·별개 방 분할·미확정 노드를 검수 자료와 대조한다. 남은 후보와 미매핑 목록을 기록하고 #21 전체 완료로 보고하지 않는다.
2. `POST /api/admin/index/places/reindex`로 장소 인덱스를 사전 생성한다. 이 API는 플래그가 꺼져 있어도 후보 문서 수·대표 ID·토큰·샘플 질의를 검증하고 `places-current` alias를 교체한다. 공개 검색의 플래그는 바꾸지 않는다. 기존 `nodes` 인덱스도 최신 상태로 유지하고, 검수된 장소 한 건과 미확정 노드 검색을 합치는 동작은 격리 테스트로 먼저 검증한다.
3. 쓰기 제한 구간에서 마지막 변경분을 반영한다. 모든 서버 인스턴스에 `PLACE_MODEL_ENABLED=true`와 같은 장소 데이터를 적용하여 서버를 재기동하거나 컨테이너를 재생성한다. 기동 시 노드 색인과 장소 색인을 모두 동기화한다. 설정 파일 수정이나 배포 workflow 성공만으로 활성화 완료를 보고하지 않는다.
4. 공개 검색에서 확정 장소당 한 건, 미매핑 노드의 원래 ID·`placeId=null`, 등록된 별칭, 두 결과를 합친 최종 `limit`를 확인한다. 미매핑 노드가 이름이 같다는 이유로 검색에서 사라지거나 매핑된 문이 중복 노출되지 않아야 한다.
5. `POST /api/admin/graph/reload`와 `GET /api/admin/graph/status`로 장소 관계를 포함한 그래프 적재 세대·성공 시각·`retryPending=false`를 확인한다. 단일 서버의 성공만으로 다중 서버 전체 완료를 판단하지 않는다.
6. T501 같은 검수된 두 문, 같은 번호의 별개 방, 단일 문, 출입구 없는 동일 건물, 양쪽 다중 문 경로, 거리 0 엘리베이터, 미매핑 POI/출입구의 숫자 ID 경로, 기존 소개와 v2 편집 보존을 확인한다. `SAME_PLACE`는 HTTP 200과 빈 `routes`를 반환하므로 프론트의 성공 처리 여부도 인계한다.
7. 활성화 후 실패하면 새 스키마를 이해하는 호환 서비스에서 플래그를 끄고 서버를 재생성하여 기존 노드 검색·길찾기로 되돌린다. 즉시 구형 바이너리로 내리거나 새 매핑을 임의로 삭제하지 않는다. 원본 노드 ID와 기존 인덱스를 보존한다.

재색인 응답의 `indexed`는 `/places/reindex`에서 장소 문서 수다. `/index/reindex`는 활성화 상태에서 두 인덱스를 재생성하되 **장소 문서 수만** 반환하고, 비활성화 상태에서는 노드 문서 수를 반환한다. 전체 검색 결과 수나 매핑 완료 비율로 해석하지 않는다.

노드 색인은 두 모드에서 계속 갱신한다. 장소 모드에서도 노드 이름·별칭·삭제와 부모 이름·별칭 변경을 반영하며, 부모 변경은 직계 자식 호실 토큰도 갱신한다. 검색 시 현재 DB의 검색 가능 여부와 장소 소속을 먼저 필터링하므로 이미 매핑한 문은 노드 검색 결과에 중복 포함되지 않는다. 장소 색인 실패는 DB 큐에 기록해 활성 모드에서 재시도하고, 노드 색인 실패는 로그와 전체 재색인으로 복구한다.

활성 모드의 자동완성은 요청당 SQL 2회와 최대 ES 검색 2회를 사용한다. 서로 다른 인덱스의 `_score`는 각각의 문서 통계에 따른 상대 점수이므로, 전환 후 응답 지연과 장소·미매핑 결과의 순위를 함께 확인한다.

`mappingReadyForActivation=true`만으로 활성화 완료를 확정하지 않는다. 반대로 검수된 별개 장소 분할이나 미확정 노드가 남아 `false`인 경우에는 확정 범위와 검색 보존 증거를 함께 보고한다. 재색인·모든 인스턴스 그래프 적재·API 회귀의 실행 증거는 별도로 남긴다. 이 문서는 절차와 계약이며 서버 활성화 실행 완료 기록이 아니다. Z3/Z4 건물 노드와 특별 호실 소개 원문 확보는 후속 작업으로 남긴다.
