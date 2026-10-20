package com.honggwart.map.domain.place.application;

import com.honggwart.map.domain.place.domain.PlaceView;
import com.honggwart.map.global.exception.*;
import java.util.*;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PlaceAdminService {
    private final PlaceCommands commands;
    private final NamedParameterJdbcTemplate jdbc;
    public PlaceAdminService(PlaceCommands commands,NamedParameterJdbcTemplate jdbc){this.commands=commands;this.jdbc=jdbc;}
    @Transactional
    public List<PlaceView> change(PlaceCommands.ChangeSet changes,Map<Long,Long> expectedLayerRevisions){
        commands.validateStructure(changes);
        Set<Long> layers=commands.affectedLayerIds(changes);
        for(long id:new TreeSet<>(layers)){
            Long revision=jdbc.queryForObject("select revision from map_layer where id=:id for update",Map.of("id",id),Long.class);
            if(expectedLayerRevisions==null||!Objects.equals(expectedLayerRevisions.get(id),revision))
                throw new CustomException(ErrorCode.LAYER_CONFLICT,"관련 레이어 revision이 필요하거나 변경되었습니다: "+id);
        }
        commands.lockNodes(changes,Map.of());
        if(!layers.equals(commands.affectedLayerIds(changes)))throw new CustomException(ErrorCode.LAYER_CONFLICT,"노드 소유 레이어가 변경되었습니다. 다시 검토하세요.");
        List<PlaceView> result=commands.apply(changes,Map.of());
        if(!layers.isEmpty())jdbc.update("update map_layer set revision=revision+1,updated_at=now() where id in (:ids)",Map.of("ids",layers));
        return result;
    }
}
