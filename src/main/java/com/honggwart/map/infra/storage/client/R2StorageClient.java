package com.honggwart.map.infra.storage.client;

import com.honggwart.map.global.exception.CustomException;
import com.honggwart.map.global.exception.ErrorCode;
import com.honggwart.map.global.property.R2StorageProperties;
import com.honggwart.map.infra.storage.dto.PresignedPhotoUrl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;

/** Signs registered object keys locally; never uploads or checks whether an object exists. */
@Component
public class R2StorageClient {
    private static final Logger log = LoggerFactory.getLogger(R2StorageClient.class);
    private final S3Presigner presigner;
    private final R2StorageProperties properties;

    public R2StorageClient(S3Presigner presigner, R2StorageProperties properties) {
        this.presigner = presigner;
        this.properties = properties;
    }

    public PresignedPhotoUrl generateDownloadUrl(String objectKey) {
        if (objectKey == null || objectKey.isBlank()) {
            throw new CustomException(ErrorCode.INVALID_PARAMETER);
        }
        GetObjectRequest object = GetObjectRequest.builder()
                .bucket(properties.getBucket())
                .key(objectKey)
                .build();
        GetObjectPresignRequest request = GetObjectPresignRequest.builder()
                .signatureDuration(properties.getDownloadUrlTtl())
                .getObjectRequest(object)
                .build();
        try {
            var signed = presigner.presignGetObject(request);
            return new PresignedPhotoUrl(signed.url().toString(), signed.expiration());
        } catch (SdkException exception) {
            // Do not log object keys, credentials or a potentially signed URL from an SDK exception.
            log.error("R2 GET URL 서명에 실패했습니다 ({})", exception.getClass().getSimpleName());
            throw new CustomException(ErrorCode.STORAGE_PRESIGN_FAILED);
        }
    }
}
