package com.wanted.chagok.screen.target.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.wanted.chagok.domain.cycle.api.ItemStatus;
import com.wanted.chagok.screen.target.dto.TargetListResponse;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 문자 초안 템플릿 (04 F-CON-01, D-81): 변수가 모두 들어가고, 도래가 먼저이며, 끝에 수신거부 안내가 고정으로 붙고 홍보 문구가 없다. DB 없음. */
class MessageDraftTemplateTest {

    private static TargetListResponse.TargetItem item(long id, String name, ItemStatus status, LocalDate baseDate) {
        return new TargetListResponse.TargetItem(id, name, status, baseDate.plusMonths(6), baseDate, null, null);
    }

    private static TargetListResponse.Item vehicle(long vehicleId, String plate, TargetListResponse.TargetItem... items) {
        return new TargetListResponse.Item(40, "김민수", "010-0000-0001", vehicleId, plate, List.of(items), null, null);
    }

    @Test
    @DisplayName("변수: 정비소명·고객명·차량번호·항목·상태·마지막 기록일·정비소 연락처가 모두 본문에 들어간다")
    void containsEveryVariable() {
        String text = MessageDraftTemplate.build("차곡카센터", "02-1234-5678", "김민수",
            List.of(vehicle(1, "12가0001", item(1, "엔진오일", ItemStatus.DUE, LocalDate.of(2026, 5, 14)))));

        assertThat(text).contains("[차곡카센터]", "김민수님", "12가0001", "엔진오일", "정비 시기가 되었습니다",
            "마지막 기록일 2026-05-14", "문의: 02-1234-5678");
    }

    @Test
    @DisplayName("끝에 수신거부 안내 한 줄이 고정으로 붙는다 — 「수신을 원하지 않으시면 {정비소 연락처}로 알려 주세요」 (D-81, POL-115)")
    void endsWithTheOptOutLine() {
        String text = MessageDraftTemplate.build("차곡카센터", "02-1234-5678", "김민수",
            List.of(vehicle(1, "12가0001", item(1, "엔진오일", ItemStatus.SOON, LocalDate.of(2026, 5, 14)))));

        assertThat(text).endsWith("수신을 원하지 않으시면 02-1234-5678로 알려 주세요");
        assertThat(text).contains("정비 시기가 다가오고 있습니다");
    }

    @Test
    @DisplayName("한 차량 안에서는 도래 항목이 앞, 같은 상태끼리는 받은 순서(항목 sortOrder) 그대로")
    void dueItemsComeFirstInsideAVehicle() {
        String text = MessageDraftTemplate.build("차곡카센터", "02-1234-5678", "김민수", List.of(vehicle(1, "12가0001",
            item(1, "엔진오일", ItemStatus.SOON, LocalDate.of(2026, 5, 14)),
            item(2, "브레이크패드", ItemStatus.DUE, LocalDate.of(2025, 11, 20)),
            item(3, "배터리", ItemStatus.DUE, LocalDate.of(2023, 11, 20)))));

        assertThat(text.indexOf("브레이크패드")).isLessThan(text.indexOf("배터리"));
        assertThat(text.indexOf("배터리")).isLessThan(text.indexOf("엔진오일"));
    }

    @Test
    @DisplayName("여러 차량은 한 문자에 묶이고 받은 차량 순서(도래 차량 먼저)를 지킨다")
    void severalVehiclesInOneMessage() {
        String text = MessageDraftTemplate.build("차곡카센터", "02-1234-5678", "김민수", List.of(
            vehicle(2, "34나0002", item(1, "엔진오일", ItemStatus.DUE, LocalDate.of(2026, 5, 14))),
            vehicle(1, "12가0001", item(3, "배터리", ItemStatus.SOON, LocalDate.of(2023, 12, 14)))));

        assertThat(text.indexOf("34나0002")).isLessThan(text.indexOf("12가0001"));
        assertThat(text.split("수신을 원하지 않으시면")).hasSize(2); // 수신거부 안내는 문자 하나에 한 번
    }

    @Test
    @DisplayName("정비 시기 안내만 있고 홍보 문구(할인·이벤트·쿠폰·광고)는 없다")
    void noPromotion() {
        String text = MessageDraftTemplate.build("차곡카센터", "02-1234-5678", "김민수",
            List.of(vehicle(1, "12가0001", item(1, "엔진오일", ItemStatus.DUE, LocalDate.of(2026, 5, 14)))));

        assertThat(text).doesNotContain("할인", "이벤트", "쿠폰", "광고", "(광고)");
    }

    @Test
    @DisplayName("회귀: 저장된 템플릿이 없을 때(기본 본문)의 출력이 P1 고정 문장과 글자 단위로 같다 (P2-A2)")
    void defaultOutputIsByteIdenticalToTheFixedTemplate() {
        String expected = "[차곡카센터] 김민수님, 안녕하세요.\n"
            + "차량 정비 시기를 안내드립니다.\n"
            + "\n12가0001\n"
            + "- 엔진오일: 정비 시기가 되었습니다 (마지막 기록일 2026-05-14)\n"
            + "\n34나0002\n"
            + "- 배터리: 정비 시기가 다가오고 있습니다 (마지막 기록일 2023-12-14)\n"
            + "\n문의: 02-1234-5678\n"
            + "\n수신을 원하지 않으시면 02-1234-5678로 알려 주세요";
        List<TargetListResponse.Item> vehicles = List.of(
            vehicle(1, "12가0001", item(1, "엔진오일", ItemStatus.DUE, LocalDate.of(2026, 5, 14))),
            vehicle(2, "34나0002", item(3, "배터리", ItemStatus.SOON, LocalDate.of(2023, 12, 14))));

        assertThat(MessageDraftTemplate.build("차곡카센터", "02-1234-5678", "김민수", vehicles)).isEqualTo(expected);
    }

    @Test
    @DisplayName("저장된 본문: 변수 4개를 채우고 수신거부 줄은 서버가 맨 끝에 붙인다")
    void storedBodyGetsVariablesAndOptOut() {
        String text = MessageDraftTemplate.build("{정비소명}에서 {고객명}님께\n{차량목록}\n전화 {정비소연락처}", "차곡카센터", "02-1234-5678", "김민수",
            List.of(vehicle(1, "12가0001", item(1, "엔진오일", ItemStatus.DUE, LocalDate.of(2026, 5, 14)))));

        assertThat(text).startsWith("차곡카센터에서 김민수님께\n\n12가0001\n- 엔진오일")
            .endsWith("전화 02-1234-5678\n\n수신을 원하지 않으시면 02-1234-5678로 알려 주세요");
    }

    @Test
    @DisplayName("본문이 수신거부 줄을 중간에 쓰고 뒤에 글이 이어지면 맨 끝에 한 번 더 붙는다(맨 끝 보장, 계약 ⑦)")
    void optOutAlwaysEndsTheMessage() {
        String text = MessageDraftTemplate.build("수신을 원하지 않으시면 {정비소연락처}로 알려 주세요\n{차량목록}\n감사합니다", "차곡카센터", "02-1234-5678", "김민수",
            List.of(vehicle(1, "12가0001", item(1, "엔진오일", ItemStatus.DUE, LocalDate.of(2026, 5, 14)))));

        assertThat(text).endsWith("\n\n수신을 원하지 않으시면 02-1234-5678로 알려 주세요");
        assertThat(text.split("수신을 원하지 않으시면")).hasSize(3);
    }

    @Test
    @DisplayName("본문이 그 줄로 끝나면(뒤 공백·줄바꿈은 무시) 중복해서 붙이지 않는다")
    void doesNotDuplicateTheOptOutLine() {
        String text = MessageDraftTemplate.build("{차량목록}\n수신을 원하지 않으시면 {정비소연락처}로 알려 주세요", "차곡카센터", "02-1234-5678", "김민수",
            List.of(vehicle(1, "12가0001", item(1, "엔진오일", ItemStatus.DUE, LocalDate.of(2026, 5, 14)))));

        assertThat(text.split("수신을 원하지 않으시면")).hasSize(2);
        assertThat(text).endsWith("수신을 원하지 않으시면 02-1234-5678로 알려 주세요");
    }

    @Test
    @DisplayName("고객명에 변수 모양이 들어 있어도 다시 치환하지 않는다")
    void doesNotSubstituteTwice() {
        String text = MessageDraftTemplate.build("{고객명}님 {정비소연락처}\n{차량목록}", "차곡카센터", "02-1234-5678", "{정비소명}",
            List.of(vehicle(1, "12가0001", item(1, "엔진오일", ItemStatus.DUE, LocalDate.of(2026, 5, 14)))));

        assertThat(text).startsWith("{정비소명}님 02-1234-5678");
    }
}
