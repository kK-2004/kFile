package com.kk.openapi.service;

import com.kk.openapi.entity.OpenApp;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import static org.assertj.core.api.Assertions.*;

class OpenAppUploadPolicyTest {
    @Test void unconfiguredAppAllowsAnyTypeLikeBeforeUpgrade() {
        OpenApp app = new OpenApp();
        OpenAppUploadPolicy.validateType(app, "application/pdf");
        OpenAppUploadPolicy.validateType(app, "application/octet-stream");
    }
    @Test void mediaGroupsRejectDocumentsWith415() {
        OpenApp app = new OpenApp();
        OpenAppUploadPolicy.configure(app, List.of("image/*", "audio/*", "video/*"), 1024);
        OpenAppUploadPolicy.validateType(app, "image/png");
        OpenAppUploadPolicy.validateType(app, "audio/mpeg");
        OpenAppUploadPolicy.validateType(app, "video/mp4");
        assertThatThrownBy(() -> OpenAppUploadPolicy.validateType(app, "application/pdf"))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.UNSUPPORTED_MEDIA_TYPE));
    }
    @Test void customTypesAndSizeBoundary() {
        OpenApp app = new OpenApp();
        OpenAppUploadPolicy.configure(app, List.of("application/pdf", "text/*"), 1024);
        OpenAppUploadPolicy.validateType(app, "application/pdf");
        OpenAppUploadPolicy.validateType(app, "text/plain; charset=utf-8");
        OpenAppUploadPolicy.validateSize(app, 1024);
        assertThatThrownBy(() -> OpenAppUploadPolicy.validateSize(app, 1025))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.PAYLOAD_TOO_LARGE));
        assertThatThrownBy(() -> OpenAppUploadPolicy.validateSize(app, 0)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> OpenAppUploadPolicy.validateType(app, "image/png")).isInstanceOf(ResponseStatusException.class);
    }
    @Test void rejectsEmptyAndMalformedConfiguration() {
        OpenApp app = new OpenApp();
        assertThatThrownBy(() -> OpenAppUploadPolicy.configure(app, List.of(), 100)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> OpenAppUploadPolicy.configure(app, List.of("pdf"), 100)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> OpenAppUploadPolicy.configure(app, List.of("image/*"), -1)).isInstanceOf(IllegalArgumentException.class);
    }
}
