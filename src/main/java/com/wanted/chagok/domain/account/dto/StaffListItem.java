package com.wanted.chagok.domain.account.dto;

import com.wanted.chagok.domain.account.entity.Staff;
import com.wanted.chagok.global.auth.StaffRole;

/** API 25 응답의 한 줄 (08 25): {@code { staffId, loginId, name, role }}. 비밀번호 해시 등 다른 값은 싣지 않는다. */
public record StaffListItem(long staffId, String loginId, String name, StaffRole role) {

    public static StaffListItem from(Staff staff) {
        return new StaffListItem(staff.getId(), staff.getLoginId(), staff.getName(), staff.getRole());
    }
}
