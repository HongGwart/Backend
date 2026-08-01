package com.honggwart.map.domain.node.domain;

import com.honggwart.map.domain.common.model.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * 노드 별칭 (DATA_MODEL.md §1).
 *
 * <p>상징 노드 별칭("공학관"·"T동"·"T")과 개별 노드 별칭("전자공학과 사무실")을 모두 수용한다.
 * SEARCH.md §3의 토큰 펼침이 이 두 층위를 조합해 검색 토큰을 만든다 —
 * 부모 상징 노드의 별칭 × 자식 노드의 호실.
 */
@Entity
@Table(
        name = "node_alias",
        uniqueConstraints = @UniqueConstraint(columnNames = {"node_id", "alias"})
)
@Getter
@Setter
@Builder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
@EqualsAndHashCode(of = "id", callSuper = false)
public class NodeAlias extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "node_id", nullable = false)
    private Node node;

    @Column(name = "alias", nullable = false, length = 200)
    private String alias;
}
