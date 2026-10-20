package com.honggwart.map.domain.place.application;

import com.honggwart.map.domain.place.domain.*;
import com.honggwart.map.domain.placeinfo.application.PlaceInfoService;
import com.honggwart.map.domain.placeinfo.dto.PlaceInfoDtos.PlaceInfoResponse;
import com.honggwart.map.global.exception.*;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

@Service
@Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
public class PlaceQueryService {
    public record Detail(UUID placeId,String kind,String displayName,UUID buildingPlaceId,
                         @Schema(description="ROOM의 대표 출입구 층. 모든 접근 가능 층은 accessFloors를 사용한다.") String floor,
                         @Schema(description="ROOM의 대표 출입구 층 순서") Integer floorOrder,
                         String roomNumber,String status,boolean searchable,Long legacyNodeId,long version,
                         List<String> aliases,List<PlaceMember> entrances,
                         @Schema(description="실제 출입구의 층 목록. 중복 제거 후 floorOrder, floor 순으로 정렬하며 건물 앵커는 제외한다.")
                         List<PlaceFloor> accessFloors,PlaceInfoResponse placeInfo,FacilityContent facility) {}
    public record Batch(List<Detail> items,List<UUID> missingPlaceIds) {}
    private final PlaceCatalog catalog;
    private final PlaceInfoService introductions;
    public PlaceQueryService(PlaceCatalog catalog,PlaceInfoService introductions){this.catalog=catalog;this.introductions=introductions;}
    public Detail get(UUID id){return detail(catalog.find(id).orElseThrow(()->new CustomException(ErrorCode.PLACE_NOT_FOUND)));}
    public Batch batch(List<UUID> ids){
        if(ids==null||ids.isEmpty()||ids.size()>100||ids.stream().anyMatch(Objects::isNull))throw new CustomException(ErrorCode.INVALID_PARAMETER);
        Map<UUID,PlaceView> found=new HashMap<>();catalog.findAll(ids).forEach(p->found.put(p.id(),p));
        List<Detail> items=new ArrayList<>();List<UUID> missing=new ArrayList<>();
        for(UUID id:new LinkedHashSet<>(ids)){if(found.containsKey(id))items.add(detail(found.get(id)));else missing.add(id);}
        return new Batch(items,missing);
    }
    private Detail detail(PlaceView p){
        return new Detail(p.id(),p.kind(),p.displayName(),p.buildingPlaceId(),p.floor(),p.floorOrder(),p.roomNumber(),p.status(),
            p.searchable(),p.legacyNodeId(),p.version(),p.aliases(),p.members().stream().filter(PlaceMember::access).toList(),
            p.accessFloors(),p.legacyNodeId()==null?null:introductions.place(p.legacyNodeId()),catalog.facility(p.id()).orElse(null));
    }
}
