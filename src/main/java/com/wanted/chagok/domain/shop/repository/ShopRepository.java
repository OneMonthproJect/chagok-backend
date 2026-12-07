package com.wanted.chagok.domain.shop.repository;

import com.wanted.chagok.domain.shop.entity.Shop;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ShopRepository extends JpaRepository<Shop, Long> {

    /** API 31: 모든 정비소(정지 포함), {@code shopId} 오름차순. 서비스 관리자 전용이라 정비소 조건이 없다(08 8.1 31). */
    List<Shop> findAllByOrderByIdAsc();

    /**
     * 정비소 행을 잠가 읽는다(P2-E1). 사업장정보·운영시간 version 비교·증가와 임시 휴무 추가·삭제가 같은 정비소에서 겹쳐도 차례로 처리된다
     * (관리자 54는 아직 이 잠금·version을 쓰지 않는다 — chagok-docs#349 결정 뒤). 사장 API는 토큰의 {@code shopId}만 넘긴다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from Shop s where s.id = :id")
    Optional<Shop> findForUpdate(@Param("id") Long id);

    /** 정비소 행 공유 잠금(P2-E1 16·19): 예약끼리는 서로 막지 않고, 운영시간 저장(70)·임시 휴무 추가(71)의 배타 잠금과는 차례로 처리된다. */
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("select s from Shop s where s.id = :id")
    Optional<Shop> lockForShare(@Param("id") Long id);

    /**
     * 사업자등록번호 중복(D-104, chagok-docs#349): 자기 정비소를 뺀 다른 정비소에 같은 번호가 있는가(54·68). 비교 값은 저장 형식과 같은
     * 숫자 10자리다. 빈 값({@code ''}, V2 이전 정비소)은 호출하는 쪽({@code BrnDuplicateCheck})이 넘기지 않는다.
     */
    boolean existsByBrnAndIdNot(String brn, Long id);

    /** 사업자등록번호 중복(D-104): 새 정비소(32)는 아직 id가 없어 모든 정비소와 비교한다. */
    boolean existsByBrn(String brn);
}
