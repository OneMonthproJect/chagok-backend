package com.wanted.chagok.domain.contact.repository;

import com.wanted.chagok.domain.contact.entity.MessageTemplate;
import com.wanted.chagok.domain.contact.entity.MessageTemplateType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** 문자 템플릿. 정비소 데이터이므로 모든 조회·삭제에 {@code shopId} 조건이 들어간다 (CONVENTIONS 4장, 07 I-3, 시험 X24). */
public interface MessageTemplateRepository extends JpaRepository<MessageTemplate, Long> {

    Optional<MessageTemplate> findByShopIdAndType(Long shopId, MessageTemplateType type);

    /** 기본으로 되돌리기(API 64): 그 정비소의 그 유형 행을 지운다. 없으면 0. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("delete from MessageTemplate t where t.shopId = :shopId and t.type = :type")
    int deleteByShopIdAndType(@Param("shopId") Long shopId, @Param("type") MessageTemplateType type);
}
