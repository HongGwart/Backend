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

/** Source-backed building content, independent of editable graph properties. */
@Entity
@Table(name = "building_profile")
@Getter
@Setter
@Builder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
@EqualsAndHashCode(of = "buildingNodeId", callSuper = false)
public class BuildingProfile extends BaseEntity {
    @Id
    @Column(name = "building_node_id")
    private Long buildingNodeId;

    @Column(name = "building_code", nullable = false, unique = true, length = 20)
    private String buildingCode;

    /** Official source name; it does not overwrite the graph node's name. */
    @Column(name = "building_name", nullable = false, length = 200)
    private String buildingName;

    @Column(name = "introduction", length = 500)
    private String introduction;

    @Column(name = "main_entrance_text", columnDefinition = "text")
    private String mainEntranceText;

    @Column(name = "operating_hours_text", length = 100)
    private String operatingHoursText;

    @Column(name = "facility_inventory_complete", nullable = false)
    private boolean facilityInventoryComplete;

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
