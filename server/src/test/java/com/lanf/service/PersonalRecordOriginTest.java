package com.lanf.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lanf.dto.InviteRecordDTO;
import com.lanf.interceptor.UserIdentityInterceptor;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PersonalRecordOriginTest {
    @Test void onlyServerAttributeCanEstablishOrderActor() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addParameter("openid", "other");
        request.addHeader("X-Openid", "other");
        assertNull(OrderRecordOrigin.actor(request));
        request.setAttribute(UserIdentityInterceptor.ATTR_USER_OPENID, "ExactCase");
        assertEquals("ExactCase", OrderRecordOrigin.actor(request));
    }

    @Test void anonymousOrderCannotBeStampedFromItsBody() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        new OrderRecordOrigin(jdbc).record(3, null);
        verifyNoInteractions(jdbc);
    }

    @Test void authenticatedOrderRequiresPersistedOrigin() {
        OrderRecordOrigin origin = new OrderRecordOrigin(mock(JdbcTemplate.class));
        assertThrows(com.lanf.common.ApiException.class, () -> origin.record(7, "customer"));
    }

    @Test void evenPopulatedPrivateInviteFieldsAreNeverSerialized() {
        InviteRecordDTO item = new InviteRecordDTO();
        item.setInvitee_openid("hidden");
        item.setPhone("hidden");
        item.setAvatar("hidden");
        item.setFirst_order_no("hidden");
        item.setName("受邀好友");
        JsonNode json = new ObjectMapper().valueToTree(item);
        assertFalse(json.has("invitee_openid"));
        assertFalse(json.has("phone"));
        assertFalse(json.has("avatar"));
        assertFalse(json.has("first_order_no"));
        assertEquals("受邀好友", json.get("name").asText());
    }
}
