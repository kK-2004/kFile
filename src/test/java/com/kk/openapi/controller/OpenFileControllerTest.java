package com.kk.openapi.controller;

import com.kk.openapi.OpenAppPrincipal;
import com.kk.openapi.entity.OpenApp;
import com.kk.openapi.service.OpenAppService;
import com.kk.openapi.service.OpenFileService;
import com.kk.share.service.ShareLinkService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OpenFileControllerTest {

    @Mock private OpenFileService openFileService;
    @Mock private OpenAppService openAppService;

    private OpenFileController controller;
    private OpenApp app;
    private Authentication auth;

    @BeforeEach
    void setUp() {
        controller = new OpenFileController(openFileService, openAppService);
        ReflectionTestUtils.setField(controller, "publicBaseUrl", "https://file.example.com/");
        app = new OpenApp();
        app.setId(7L);
        app.setAppName("demo");
        auth = new UsernamePasswordAuthenticationToken(new OpenAppPrincipal(7L, "demo"), null);
        when(openAppService.requireApp(7L)).thenReturn(app);
    }

    @Test
    void returnsAbsoluteStableCdnUrlForSdk() {
        when(openFileService.cdnLink(app, 9L, null))
                .thenReturn(new OpenFileService.CdnLinkResult("token", 0L, true, "image/png"));

        OpenFileController.CdnLinkResponse response = controller.cdnLink(
                new OpenFileController.CdnLinkReq(9L, null), auth, new MockHttpServletRequest());

        assertThat(response.url()).isEqualTo("https://file.example.com/file/cdn/token");
        assertThat(response.expiresIn()).isZero();
        assertThat(response.permanent()).isTrue();
        assertThat(response.contentType()).isEqualTo("image/png");
    }

    @Test
    void returnsAbsoluteSharePageUrl() {
        when(openFileService.shareLink(app, 9L, 600L, "a.pdf"))
                .thenReturn(new ShareLinkService.CreatedShare("Ab3", 1700000000000L));

        OpenFileController.ShareLinkResponse response = controller.shareLink(
                new OpenFileController.ShareLinkReq(9L, 600L, "a.pdf"), auth, new MockHttpServletRequest());

        assertThat(response.code()).isEqualTo("Ab3");
        assertThat(response.url()).isEqualTo("https://file.example.com/share?s=Ab3");
        assertThat(response.expireAt()).isEqualTo(1700000000000L);
    }

    @Test
    void shareLinkFallsBackToRequestOrigin() {
        ReflectionTestUtils.setField(controller, "publicBaseUrl", "");
        when(openFileService.shareLink(app, 9L, null, null))
                .thenReturn(new ShareLinkService.CreatedShare("Ab3", null));
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/open/share-links");
        request.setScheme("https");
        request.setServerName("cc.local");
        request.setServerPort(8443);

        OpenFileController.ShareLinkResponse response = controller.shareLink(
                new OpenFileController.ShareLinkReq(9L, null, null), auth, request);

        assertThat(response.url()).isEqualTo("https://cc.local:8443/share?s=Ab3");
        assertThat(response.expireAt()).isNull();
    }
}
