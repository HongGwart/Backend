package com.honggwart.map.domain.photo.application;

import com.honggwart.map.domain.photo.dao.PlacePhotoRepository;
import com.honggwart.map.domain.photo.dto.PlacePhotoDtos.PhotoResponse;
import com.honggwart.map.domain.photo.dto.PlacePhotoDtos.PlacePhotoBatchResponse;
import com.honggwart.map.domain.photo.dto.PlacePhotoDtos.PlacePhotosResponse;
import com.honggwart.map.global.exception.CustomException;
import com.honggwart.map.global.exception.ErrorCode;
import com.honggwart.map.infra.storage.client.R2StorageClient;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class PlacePhotoService {
    public static final int MAX_BATCH_SIZE = 100;

    private final PlacePhotoRepository photos;
    private final R2StorageClient storage;

    public PlacePhotoService(PlacePhotoRepository photos, R2StorageClient storage) {
        this.photos = photos;
        this.storage = storage;
    }

    public PlacePhotosResponse get(UUID placeId) {
        if (placeId == null) throw new CustomException(ErrorCode.INVALID_PARAMETER);
        List<String> keys = photos.findAll(List.of(placeId)).get(placeId);
        if (keys == null) throw new CustomException(ErrorCode.PLACE_NOT_FOUND);
        return response(placeId, keys);
    }

    public PlacePhotoBatchResponse batch(List<UUID> placeIds) {
        if (placeIds == null || placeIds.isEmpty() || placeIds.size() > MAX_BATCH_SIZE
                || placeIds.stream().anyMatch(Objects::isNull)) {
            throw new CustomException(ErrorCode.INVALID_PARAMETER);
        }
        var distinctIds = new LinkedHashSet<>(placeIds);
        Map<UUID, List<String>> found = photos.findAll(distinctIds);
        List<PlacePhotosResponse> items = new ArrayList<>();
        List<UUID> missing = new ArrayList<>();
        for (UUID id : distinctIds) {
            List<String> keys = found.get(id);
            if (keys == null) missing.add(id);
            else items.add(response(id, keys));
        }
        return new PlacePhotoBatchResponse(items, missing);
    }

    private PlacePhotosResponse response(UUID placeId, List<String> keys) {
        return new PlacePhotosResponse(placeId, keys.stream().map(key -> {
            var signed = storage.generateDownloadUrl(key);
            return new PhotoResponse(signed.url(), signed.expiresAt());
        }).toList());
    }
}
