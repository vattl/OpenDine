package com.lanf.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lanf.service.impl.WechatMiniProgramAuthServiceImpl;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestTemplate;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class WechatExchangeIdentityTest {
    private final RestTemplate provider = mock(RestTemplate.class);
    private final IUserService users = mock(IUserService.class);
    private final WechatMiniProgramAuthServiceImpl auth =
            new WechatMiniProgramAuthServiceImpl(provider, new ObjectMapper(), users);

    private void exchangeReturns(String identity) {
        when(provider.getForObject(anyString(), eq(String.class))).thenReturn(
                "{\"openid\":\"" + identity + "\",\"session_key\":\"synthetic\"}");
    }

    @Test void paddedIdentityIsRejectedBeforeLookup() {
        exchangeReturns(" alice ");
        assertThrows(IllegalStateException.class, () -> auth.exchangeCodeForOpenid("test"));
        verifyNoInteractions(users);
    }

    @Test void opaqueProviderIdentityIsCommittedBeforeLoginReturns() {
        exchangeReturns("Alice");
        org.junit.jupiter.api.Assertions.assertEquals("Alice", auth.exchangeCodeForOpenid("test"));
        verify(users).persistOfficialWechatLogin("Alice", "synthetic");
    }

    @Test void failedCommitCannotCompleteLogin() {
        exchangeReturns("Alice");
        doThrow(new IllegalStateException("commit failed")).when(users)
                .persistOfficialWechatLogin("Alice", "synthetic");
        assertThrows(IllegalStateException.class, () -> auth.exchangeCodeForOpenid("test"));
    }

    @Test void callerStringCannotCreateAnIdentity() {
        org.junit.jupiter.api.Assertions.assertNull(auth.resolveOpenid("Alice", null));
        verifyNoInteractions(users);
    }
}
