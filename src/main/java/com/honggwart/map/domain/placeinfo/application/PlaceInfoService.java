package com.honggwart.map.domain.placeinfo.application;

import static com.honggwart.map.domain.placeinfo.dto.PlaceInfoDtos.*;
import static com.honggwart.map.domain.placeinfo.dao.PlaceInfoReadRepository.*;

import com.honggwart.map.domain.placeinfo.dao.PlaceInfoReadRepository;
import com.honggwart.map.global.exception.CustomException;
import com.honggwart.map.global.exception.ErrorCode;
import java.util.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class PlaceInfoService {
    public static final int MAX_BATCH_SIZE = 100;
    private static final Logger log = LoggerFactory.getLogger(PlaceInfoService.class);
    private final PlaceInfoReadRepository repository;

    public PlaceInfoService(PlaceInfoReadRepository repository) { this.repository = repository; }

    public BuildingInfoResponse building(String requestedCode) {
        String code = normalizeCode(requestedCode);
        long id = repository.buildingId(code).orElseThrow(() -> new CustomException(ErrorCode.BUILDING_NOT_FOUND));
        List<Ancestor> chain = repository.ancestry(List.of(id)).get(id);
        BuildingData data = verifiedBuilding(chain);
        if (data == null) throw new CustomException(ErrorCode.PLACE_INFO_CONFLICT,
                "건물의 종류 또는 소속 관계를 확인할 수 없습니다.");
        return new BuildingInfoResponse(id, data.code(), data.name(), data.introduction(),
                status(data.introduction()), data.mainEntranceText(), data.operatingHoursText(),
                data.inventoryComplete() ? counts(id) : null);
    }

    public PlaceInfoResponse place(long nodeId) {
        validateIds(List.of(nodeId));
        List<Ancestor> chain = repository.ancestry(List.of(nodeId)).get(nodeId);
        if (chain == null) throw new CustomException(ErrorCode.NODE_NOT_FOUND);
        return resolve(chain);
    }

    public PlaceInfoBatchResponse places(List<Long> nodeIds) {
        validateIds(nodeIds);
        List<Long> ids = new ArrayList<>(new LinkedHashSet<>(nodeIds));
        Map<Long, List<Ancestor>> chains = repository.ancestry(ids);
        List<PlaceInfoResponse> items = new ArrayList<>();
        List<Long> missing = new ArrayList<>();
        for (long id : ids) {
            if (!chains.containsKey(id)) missing.add(id);
            else items.add(resolve(chains.get(id)));
        }
        return new PlaceInfoBatchResponse(items, missing);
    }

    private PlaceInfoResponse resolve(List<Ancestor> chain) {
        Ancestor selected = chain.getFirst();
        BuildingData building = verifiedBuilding(chain);
        BuildingSummary summary = building == null ? null
                : new BuildingSummary(building.nodeId(), building.code(), building.name());
        if (selected.building() != null) {
            if (building == null || building.nodeId() != selected.id()) return unknown(selected);
            return new PlaceInfoResponse(selected.id(), PlaceKind.BUILDING, selected.displayName(), summary,
                    null, null, null, building.introduction(), IntroductionSource.BUILDING, building.nodeId(),
                    status(building.introduction()), null);
        }
        if (selected.facility() != null) {
            FacilityData facility = selected.facility();
            return new PlaceInfoResponse(selected.id(), PlaceKind.FACILITY, selected.displayName(), summary,
                    selected.floor(), selected.floorOrder(), blankToNull(selected.roomNumber()), facility.introduction(),
                    IntroductionSource.FACILITY, selected.id(), status(facility.introduction()),
                    new FacilitySummary(facility.id(), facility.category(), facility.onCampus(), facility.operatingHoursText()));
        }
        if ("POI".equals(selected.nodeType()) && blankToNull(selected.roomNumber()) != null) {
            return new PlaceInfoResponse(selected.id(), PlaceKind.ROOM, selected.displayName(), summary,
                    selected.floor(), selected.floorOrder(), selected.roomNumber(),
                    building == null ? null : building.introduction(),
                    building == null ? null : IntroductionSource.BUILDING,
                    building == null ? null : building.nodeId(),
                    building == null ? IntroductionStatus.UNRESOLVED : status(building.introduction()), null);
        }
        return unknown(selected);
    }

    private PlaceInfoResponse unknown(Ancestor selected) {
        return new PlaceInfoResponse(selected.id(), PlaceKind.UNKNOWN, selected.displayName(), null,
                selected.floor(), selected.floorOrder(), blankToNull(selected.roomNumber()),
                null, null, null, IntroductionStatus.UNRESOLVED, null);
    }

    private BuildingData verifiedBuilding(List<Ancestor> chain) {
        if (chain == null || chain.isEmpty()) return null;
        List<Ancestor> buildings = chain.stream().filter(row -> row.building() != null).toList();
        boolean broken = chain.stream().anyMatch(row -> row.cycle()
                || (row.depth() >= 100 && row.parentId() != null)
                || (row.building() != null && (!"SYMBOLIC".equals(row.nodeType()) || row.facility() != null)));
        if (broken || buildings.size() != 1) {
            log.debug("Place content building unresolved: nodeId={}, broken={}, buildingCount={}",
                    chain.getFirst().id(), broken, buildings.size());
            return null;
        }
        return buildings.getFirst().building();
    }

    private List<FacilityCount> counts(long buildingId) {
        Map<String, String> categoriesBySource = new HashMap<>();
        for (InventoryRow row : repository.inventory(List.of(buildingId))) {
            if (row.cycle() || (row.depth() >= 100 && row.hasChildren())
                    || (row.nestedBuildingId() != null && row.nestedBuildingId() != buildingId)) return null;
            if (row.facilityId() == null) continue;
            if (blankToNull(row.sourceRecordKey()) == null || blankToNull(row.category()) == null) return null;
            String previous = categoriesBySource.putIfAbsent(row.sourceRecordKey(), row.category());
            if (previous != null && !previous.equals(row.category())) return null;
        }
        Map<String, Long> counts = new TreeMap<>();
        categoriesBySource.values().forEach(category -> counts.merge(category, 1L, Long::sum));
        return counts.entrySet().stream().map(entry -> new FacilityCount(entry.getKey(), entry.getValue())).toList();
    }

    public static String normalizeCode(String value) {
        String code = value == null ? "" : value.strip().toUpperCase(Locale.ROOT);
        if (code.endsWith("동")) code = code.substring(0, code.length() - 1).strip();
        if (!code.matches("[A-Z][A-Z0-9]{0,19}"))
            throw new CustomException(ErrorCode.INVALID_PARAMETER, "buildingCode는 T, MH, Z1 같은 건물 코드여야 합니다.");
        return code;
    }

    private static void validateIds(List<Long> ids) {
        if (ids == null || ids.isEmpty() || ids.size() > MAX_BATCH_SIZE
                || ids.stream().anyMatch(id -> id == null || id <= 0))
            throw new CustomException(ErrorCode.INVALID_PARAMETER, "nodeIds에는 1~100개의 양수 노드 ID가 필요합니다.");
    }

    private static IntroductionStatus status(String text) {
        return blankToNull(text) == null ? IntroductionStatus.MISSING : IntroductionStatus.AVAILABLE;
    }

    private static String blankToNull(String text) { return text == null || text.isBlank() ? null : text; }
}
