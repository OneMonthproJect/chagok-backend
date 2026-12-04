package com.wanted.chagok.screen.booking.service;

import com.wanted.chagok.domain.contact.api.ContactReader;
import com.wanted.chagok.domain.reservation.api.ContactForLink;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * 연락 → 예약 연결의 연락 쪽 조회 (P2-E2 3단계). reservation이 contact에 의존하지 않도록 두 api를 여기서 잇는다(CONVENTIONS 3장).
 */
@Component
public class ContactForLinkAdapter implements ContactForLink {

    private final ContactReader contactReader;

    public ContactForLinkAdapter(ContactReader contactReader) {
        this.contactReader = contactReader;
    }

    @Override
    public Optional<Linkable> find(long shopId, long contactLogId) {
        return contactReader.findOwnedContact(shopId, contactLogId).map(c -> new Linkable(c.customerId(), c.result()));
    }
}
