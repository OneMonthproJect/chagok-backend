package com.wanted.chagok.domain.maintenance.controller;

import com.wanted.chagok.domain.maintenance.api.VisitRef;
import com.wanted.chagok.domain.maintenance.dto.VisitFilter;
import com.wanted.chagok.domain.maintenance.dto.VisitListResponse;
import com.wanted.chagok.domain.maintenance.service.MaintenanceService;
import com.wanted.chagok.global.auth.CurrentStaff;
import com.wanted.chagok.global.auth.LoginStaff;
import com.wanted.chagok.global.response.ApiResponse;
import com.wanted.chagok.global.web.PageLimit;
import java.time.LocalDate;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * API 11 방문 단위 정비 이력 (08 4장). 정비소는 토큰의 {@code shopId}로만 정한다. 저장(API 12)은 #42의 별도 컨트롤러.
 * P1-보완 03-2(chagok-docs#317): 선택 필터 {@code itemId}·{@code from}·{@code to}(방문일, 둘 다 포함). 형식 오류는 그 쿼리 400(0.3 타입 불일치).
 * P1-보완 03-3: API 55 방문 한 건 {@code GET /{visitKey}} — 응답은 11 {@code items[]} 한 줄과 같은 모양.
 */
@RestController
@RequestMapping("/api/vehicles/{vehicleId}/visits")
public class VisitController {

    private final MaintenanceService maintenanceService;

    public VisitController(MaintenanceService maintenanceService) {
        this.maintenanceService = maintenanceService;
    }

    @GetMapping
    public ApiResponse<VisitListResponse> list(@CurrentStaff LoginStaff staff, @PathVariable long vehicleId,
        @RequestParam(required = false) Integer page,
        @RequestParam(required = false) Integer size,
        @RequestParam(required = false) Long itemId,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ApiResponse.ok(maintenanceService.listVisits(staff.shopId(), vehicleId, PageLimit.of(page, size),
            new VisitFilter(itemId, from, to)));
    }

    /** API 55 방문 한 건 (chagok-docs#317 03-3, S-11). 형식·소유·방문 확인은 Service 한 곳에서 한다. */
    @GetMapping("/{visitKey}")
    public ApiResponse<VisitRef> get(@CurrentStaff LoginStaff staff, @PathVariable long vehicleId,
        @PathVariable String visitKey) {
        return ApiResponse.ok(maintenanceService.getVisit(staff.shopId(), vehicleId, visitKey));
    }
}
