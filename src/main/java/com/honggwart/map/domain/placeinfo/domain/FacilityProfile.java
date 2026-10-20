package com.honggwart.map.domain.placeinfo.domain;

import java.time.LocalDateTime;

import com.honggwart.map.domain.common.model.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Facility content survives replacement of the facility's category/properties. */
@Entity
@Table(name = "facility_profile")
@Getter
@Setter
@Builder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
@EqualsAndHashCode(of = "facilityId", callSuper = false)
public class FacilityProfile extends BaseEntity {
    @Id
    @Column(name = "facility_id")
    private Long facilityId;

    @Column(name = "introduction", length = 500)
    private String introduction;

    @Column(name = "operating_hours_text", length = 100)
    private String operatingHoursText;

    @Column(name = "source_record_key", nullable = false, length = 200)
    private String sourceRecordKey;

    @Column(name = "source_url", nullable = false, columnDefinition = "text")
    private String sourceUrl;

    @Column(name = "source_version", nullable = false, length = 100)
    private String sourceVersion;

    @Column(name = "imported_at", nullable = false)
    private LocalDateTime importedAt;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;
}
