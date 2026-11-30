package com.wanted.chagok.domain.account.service;

import com.wanted.chagok.domain.account.api.AssigneeRef;
import com.wanted.chagok.domain.account.api.StaffAccountManager;
import com.wanted.chagok.domain.account.api.StaffReader;
import com.wanted.chagok.domain.account.dto.StaffListItem;
import com.wanted.chagok.domain.account.entity.Staff;
import com.wanted.chagok.domain.account.repository.StaffRepository;
import com.wanted.chagok.global.auth.StaffRole;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class StaffService implements StaffReader, StaffAccountManager {

    private final StaffRepository staffRepository;

    public StaffService(StaffRepository staffRepository) {
        this.staffRepository = staffRepository;
    }

    @Override
    public Map<Long, String> findNames(long shopId, Collection<Long> staffIds) {
        if (staffIds == null || staffIds.isEmpty()) {
            return Map.of();
        }
        return staffRepository.findByShopIdAndIdIn(shopId, new HashSet<>(staffIds)).stream()
            .collect(Collectors.toMap(Staff::getId, Staff::getName, (a, b) -> a));
    }

    /**
     * API 25 정비사 계정 목록 (08 25): 그 정비소의 활성 계정(사장·정비사)을 id 순으로. 비활성화한 계정은 목록에서 빠진다(❓ 08에 정해져 있지
     * 않음 — chagok-docs#216 제안). 정비소는 토큰의 값만 쓴다(07 I-3).
     */
    public List<StaffListItem> findStaff(long shopId) {
        return staffRepository.findByShopIdAndActiveTrueOrderByIdAsc(shopId).stream().map(StaffListItem::from).toList();
    }

    /** 담당 색 팔레트 크기 (08 7.1: 8색 순환). */
    static final int COLOR_COUNT = 8;

    /**
     * 담당 후보 (API 36). {@code colorIndex}는 그 정비소 직원 전체를 id 순으로 센 순번(0부터)을 8로 나눈 나머지다.
     * 비활성 직원도 순번에 포함해야 해서(08 7.1), 활성만 거른 뒤가 아니라 전체 목록에서 순번을 매긴다.
     */
    @Override
    public List<AssigneeRef> findAssignees(long shopId) {
        // 비활성 직원(staff.active = false, F-STF-01)은 반환 목록에서만 빼고, 순번(colorIndex)은 비활성 포함 전체 기준을 그대로 둔다(08 7.1·36)
        return assignees(shopId, true);
    }

    @Override
    public List<AssigneeRef> findAssigneesIncludingInactive(long shopId) {
        return assignees(shopId, false);
    }

    private List<AssigneeRef> assignees(long shopId, boolean activeOnly) {
        List<Staff> all = staffRepository.findByShopIdOrderByIdAsc(shopId);
        return IntStream.range(0, all.size())
            .filter(i -> !activeOnly || all.get(i).isActive())
            .mapToObj(i -> new AssigneeRef(all.get(i).getId(), all.get(i).getName(), all.get(i).getRole(), i % COLOR_COUNT))
            .toList();
    }

    /** 호출한 쪽(reservation)의 쓰기 트랜잭션에 참여해 직원 행을 잠근다(D-88). */
    @Override
    @Transactional
    public void lockForAssignment(long shopId, long staffId) {
        staffRepository.findForUpdateByIdAndShopId(staffId, shopId);
    }

    @Override
    @Transactional
    public void requireActiveAssignee(long shopId, long staffId) {
        // 스칼라 잠금 읽기: 앞서 일반 조회로 영속성 컨텍스트에 올라온 Staff의 오래된 active를 보지 않고 DB의 지금 값을 읽는다(50과의 직렬화, D-88)
        boolean active = staffRepository.findActiveForUpdate(staffId, shopId).orElse(false);
        if (!active) {
            throw BusinessException.invalidField("assigneeId", "그 정비소의 사장·정비사를 선택해 주세요.");
        }
    }

    @Override
    @Transactional
    public StaffTarget lockForDeactivation(long shopId, long staffId) {
        Staff staff = staffRepository.findForUpdateByIdAndShopId(staffId, shopId)
            .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
        if (staff.getRole() == StaffRole.OWNER) {
            throw BusinessException.invalidField("staffId", "사장 계정은 비활성화할 수 없습니다.");
        }
        return new StaffTarget(staff.getId(), staff.isActive());
    }

    @Override
    @Transactional
    public void deactivate(long shopId, long staffId) {
        staffRepository.findForUpdateByIdAndShopId(staffId, shopId)
            .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND))
            .deactivate();
    }
}
