package com.wanted.chagok.domain.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.wanted.chagok.domain.account.api.AssigneeRef;
import com.wanted.chagok.domain.account.api.StaffAccountManager.StaffTarget;
import com.wanted.chagok.domain.account.entity.Staff;
import com.wanted.chagok.domain.account.repository.StaffRepository;
import com.wanted.chagok.domain.account.service.StaffService;
import com.wanted.chagok.global.auth.StaffRole;
import com.wanted.chagok.global.error.BusinessException;
import com.wanted.chagok.global.error.ErrorCode;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.BeanUtils;
import org.springframework.test.util.ReflectionTestUtils;

/** 정비사 비활성화(API 50)의 account 쪽 규칙과 36·담당 검증의 활성 조건 (F-STF-01, 08 0.1·36, X13·X15). DB 없음. */
class StaffDeactivationServiceTest {

    private final StaffRepository repository = mock(StaffRepository.class);
    private final StaffService service = new StaffService(repository);

    private static Staff staff(long id, StaffRole role, boolean active) {
        Staff staff = BeanUtils.instantiateClass(Staff.class);
        ReflectionTestUtils.setField(staff, "id", id);
        ReflectionTestUtils.setField(staff, "shopId", 1L);
        ReflectionTestUtils.setField(staff, "name", "직원" + id);
        ReflectionTestUtils.setField(staff, "role", role);
        ReflectionTestUtils.setField(staff, "active", active);
        return staff;
    }

    @Test
    @DisplayName("36: 비활성 정비사는 후보에서 빠지고, 남은 후보의 colorIndex는 비활성 포함 순서 그대로다")
    void inactiveIsExcludedButColorIndexKeepsPosition() {
        when(repository.findByShopIdOrderByIdAsc(1L)).thenReturn(List.of(
            staff(1, StaffRole.OWNER, true), staff(2, StaffRole.MECHANIC, false), staff(3, StaffRole.MECHANIC, true)));

        assertThat(service.findAssignees(1L)).containsExactly(
            new AssigneeRef(1, "직원1", StaffRole.OWNER, 0),
            new AssigneeRef(3, "직원3", StaffRole.MECHANIC, 2));
    }

    @Test
    @DisplayName("담당 확인(16·19): 활성이면 통과, 비활성·없음·남의 정비소는 같은 400 INVALID_INPUT(assigneeId)")
    void requireActiveAssignee() {
        when(repository.findActiveForUpdate(2L, 1L)).thenReturn(Optional.of(true));
        when(repository.findActiveForUpdate(3L, 1L)).thenReturn(Optional.of(false));
        when(repository.findActiveForUpdate(9L, 1L)).thenReturn(Optional.empty());

        service.requireActiveAssignee(1L, 2L);
        for (long id : new long[] {3L, 9L}) {
            assertThatThrownBy(() -> service.requireActiveAssignee(1L, id))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.code()).isEqualTo(ErrorCode.INVALID_INPUT);
                    assertThat(e.fieldErrors()).extracting("field").containsExactly("assigneeId");
                });
        }
    }

    @Test
    @DisplayName("50: 정비사는 잠그고 현재 상태를 돌려준다(이미 비활성이면 active=false)")
    void lockReturnsState() {
        when(repository.findForUpdateByIdAndShopId(2L, 1L)).thenReturn(Optional.of(staff(2, StaffRole.MECHANIC, true)));
        when(repository.findForUpdateByIdAndShopId(3L, 1L)).thenReturn(Optional.of(staff(3, StaffRole.MECHANIC, false)));

        assertThat(service.lockForDeactivation(1L, 2L)).isEqualTo(new StaffTarget(2, true));
        assertThat(service.lockForDeactivation(1L, 3L)).isEqualTo(new StaffTarget(3, false));
    }

    @Test
    @DisplayName("50: 없는 계정·다른 정비소 계정은 404 NOT_FOUND(X15), 사장 계정은 400 INVALID_INPUT(staffId)")
    void lockRejections() {
        when(repository.findForUpdateByIdAndShopId(9L, 1L)).thenReturn(Optional.empty());
        when(repository.findForUpdateByIdAndShopId(1L, 1L)).thenReturn(Optional.of(staff(1, StaffRole.OWNER, true)));

        assertThatThrownBy(() -> service.lockForDeactivation(1L, 9L))
            .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.NOT_FOUND));
        assertThatThrownBy(() -> service.lockForDeactivation(1L, 1L))
            .isInstanceOfSatisfying(BusinessException.class, e -> {
                assertThat(e.code()).isEqualTo(ErrorCode.INVALID_INPUT);
                assertThat(e.fieldErrors()).extracting("field").containsExactly("staffId");
            });
    }

    @Test
    @DisplayName("50: 비활성화는 삭제가 아니라 active=false이고, 이미 비활성이어도 다시 불러도 그대로다")
    void deactivateIsIdempotent() {
        Staff target = staff(2, StaffRole.MECHANIC, true);
        when(repository.findForUpdateByIdAndShopId(2L, 1L)).thenReturn(Optional.of(target));

        service.deactivate(1L, 2L);
        service.deactivate(1L, 2L);

        assertThat(target.isActive()).isFalse();
        assertThat(target.getName()).isEqualTo("직원2");
    }

    @Test
    @DisplayName("25: 그 정비소의 활성 계정만 id 순으로, 필요한 4개 값만 담는다")
    void findStaffListsActiveAccounts() {
        when(repository.findByShopIdAndActiveTrueOrderByIdAsc(1L)).thenReturn(List.of(
            staff(1, StaffRole.OWNER, true), staff(3, StaffRole.MECHANIC, true)));

        assertThat(service.findStaff(1L)).containsExactly(
            new com.wanted.chagok.domain.account.dto.StaffListItem(1, null, "직원1", StaffRole.OWNER),
            new com.wanted.chagok.domain.account.dto.StaffListItem(3, null, "직원3", StaffRole.MECHANIC));
    }
}
