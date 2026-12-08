package com.wanted.chagok.screen.admin.dto;

/** API 32 응답 (08 8.1 32): {@code { shopId, ownerStaffId }}. 임시 비밀번호·해시는 싣지 않는다. */
public record ShopOpenResponse(long shopId, long ownerStaffId) {
}
