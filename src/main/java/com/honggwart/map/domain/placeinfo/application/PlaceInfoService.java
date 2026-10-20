package com.honggwart.map.domain.placeinfo.application;

import static com.honggwart.map.domain.placeinfo.dto.PlaceInfoDtos.*;
import static com.honggwart.map.domain.placeinfo.dao.PlaceInfoReadRepository.*;

import com.honggwart.map.domain.placeinfo.dao.PlaceInfoReadRepository;
import com.honggwart.map.global.exception.CustomException;
import com.honggwart.map.global.exception.ErrorCode;
import java.util.*;
import com.honggwart.map.domain.place.application.PlaceCatalog;
import com.honggwart.map.domain.place.domain.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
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

    private final PlaceCatalog catalog;
    private final NamedParameterJdbcTemplate jdbc;
    public PlaceInfoService(PlaceInfoReadRepository repository) { this(repository,null,null); }
    @Autowired
    public PlaceInfoService(PlaceInfoReadRepository repository,PlaceCatalog catalog,NamedParameterJdbcTemplate jdbc) {
        this.repository=repository; this.catalog=catalog; this.jdbc=jdbc;
    }

    public BuildingInfoResponse building(String requestedCode) {
        String code = normalizeCode(requestedCode);
        long id = repository.buildingId(code).orElseThrow(() -> new CustomException(ErrorCode.BUILDING_NOT_FOUND));
        List<Ancestor> chain = repository.ancestry(List.of(id)).get(id);
        BuildingData data = verifiedBuilding(chain);
        if (data == null) throw new CustomException(ErrorCode.PLACE_INFO_CONFLICT,
                "건물의 종류 또는 소속 관계를 확인할 수 없습니다.");
        return new BuildingInfoResponse(id, data.code(), data.name(), data.introduction(),
                status(data.introduction()), data.mainEntranceText(), data.operatingHoursText(),
                data.inventoryComplete() ? counts(id) : null, catalog==null?null:catalog.forNode(id).map(PlaceView::id).orElse(null));
    }

    public PlaceInfoResponse place(long nodeId) {
        validateIds(List.of(nodeId));
        List<Ancestor> chain = repository.ancestry(List.of(nodeId)).get(nodeId);
        if (chain == null) throw new CustomException(ErrorCode.NODE_NOT_FOUND);
        return resolve(chain,context(List.of(nodeId)));
    }

    public PlaceInfoBatchResponse places(List<Long> nodeIds) {
        validateIds(nodeIds);
        List<Long> ids = new ArrayList<>(new LinkedHashSet<>(nodeIds));
        Map<Long, List<Ancestor>> chains = repository.ancestry(ids);
        ContentContext context=context(ids);
        List<PlaceInfoResponse> items = new ArrayList<>();
        List<Long> missing = new ArrayList<>();
        for (long id : ids) {
            if (!chains.containsKey(id)) missing.add(id);
            else items.add(resolve(chains.get(id),context));
        }
        return new PlaceInfoBatchResponse(items, missing);
    }

    private PlaceInfoResponse resolve(List<Ancestor> chain,ContentContext context) {
        Ancestor selected = chain.getFirst();
        if(catalog!=null) {
            PlaceView mapped=context.places().get(selected.id());
            if(mapped!=null) return resolveMapped(mapped,selected,context);
        }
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

    private record ContentContext(Map<Long,PlaceView> places,Map<UUID,BuildingData> buildings,Map<UUID,FacilityContent> facilities) {}
    private ContentContext context(Collection<Long> nodeIds) {
        if(catalog==null)return new ContentContext(Map.of(),Map.of(),Map.of());
        Map<Long,PlaceView> places=catalog.forNodes(nodeIds);
        Set<UUID> buildings=new HashSet<>(),facilities=new HashSet<>();
        for(PlaceView p:places.values()) {
            if(p.kind().equals("BUILDING"))buildings.add(p.id());
            if(p.buildingPlaceId()!=null)buildings.add(p.buildingPlaceId());
            if(p.kind().equals("FACILITY"))facilities.add(p.id());
        }
        return new ContentContext(places,repository.canonicalBuildings(buildings),catalog.facilities(facilities));
    }

    private PlaceInfoResponse resolveMapped(PlaceView p,Ancestor selected,ContentContext context) {
        UUID buildingId=p.kind().equals("BUILDING")?p.id():p.buildingPlaceId();
        BuildingData b=buildingId==null?null:context.buildings().get(buildingId);
        BuildingSummary summary=b==null?null:new BuildingSummary(b.nodeId(),b.code(),b.name());
        boolean building=p.kind().equals("BUILDING");
        if(p.kind().equals("FACILITY")) {
            FacilityContent f=context.facilities().get(p.id());
            return new PlaceInfoResponse(selected.id(),PlaceKind.FACILITY,p.displayName(),summary,p.floor(),p.floorOrder(),p.roomNumber(),
                f==null?null:f.introduction(),IntroductionSource.FACILITY,p.legacyNodeId(),status(f==null?null:f.introduction()),
                f==null?null:new FacilitySummary(f.legacyFacilityId(),f.category(),f.onCampus(),f.operatingHoursText()),p.id());
        }
        if(building||p.kind().equals("ROOM")) return new PlaceInfoResponse(selected.id(),building?PlaceKind.BUILDING:PlaceKind.ROOM,
            p.displayName(),summary,building?null:selected.floor(),building?null:selected.floorOrder(),building?null:p.roomNumber(),
            b==null?null:b.introduction(),b==null?null:IntroductionSource.BUILDING,b==null?null:b.nodeId(),
            b==null?IntroductionStatus.UNRESOLVED:status(b.introduction()),null,p.id());
        return new PlaceInfoResponse(selected.id(),PlaceKind.UNKNOWN,p.displayName(),null,p.floor(),p.floorOrder(),p.roomNumber(),
            null,null,null,IntroductionStatus.UNRESOLVED,null,p.id());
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
        if(catalog!=null) {
            PlaceView building=catalog.forNode(buildingId).orElse(null);
            if(building!=null) {
                List<InventoryRow> inventory=repository.inventory(List.of(buildingId));
                Map<Long,PlaceView> mapped=catalog.forNodes(inventory.stream().filter(r->r.facilityId()!=null).map(InventoryRow::nodeId).toList());
                for(InventoryRow row:inventory) {
                    if(row.cycle() || (row.depth()>=100&&row.hasChildren()) || (row.facilityId()!=null&&!mapped.containsKey(row.nodeId())))return null;
                }
                if(jdbc.queryForObject("""
                    select count(*) from place p left join place_facility_profile f on f.place_id=p.id
                    where p.building_place_id=:id and p.kind='FACILITY' and p.status='ACTIVE' and f.place_id is null
                    """,Map.of("id",building.id()),Long.class)>0)return null;
                return jdbc.query("""
                    select f.category,count(*) as total from place p join place_facility_profile f on f.place_id=p.id
                     where p.building_place_id=:id and p.status='ACTIVE' and f.on_campus=true group by f.category order by f.category
                    """,Map.of("id",building.id()),(rs,i)->new FacilityCount(rs.getString("category"),rs.getLong("total")));
            }
        }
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
