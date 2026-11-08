package com.kk.openapi.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.doThrow;

import com.kk.config.MinioProperties;
import com.kk.config.OssProperties;
import com.kk.openapi.entity.OpenApp;
import com.kk.share.service.ShareLinkService;
import com.kk.storage.StorageBrowserRegistry;
import com.kk.storage.StorageBrowserService;
import com.kk.storage.entity.StoredFile;
import com.kk.storage.repo.StoredFileRepository;
import com.kk.storage.service.MultipartUploadService;
import com.kk.storage.service.StoredFileService;
import com.kk.storage.service.CdnPreviewLinkService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * 开放文件 API 业务测试：数据源路由（默认/覆盖/未启用）、上传生命周期（UPLOADING→UPLOADED + openAppId 归属）、
 * 非法 path 拒绝、下载链接 clamp 与 404/越权、分片能力判断。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class OpenFileServiceTest {

    @Mock private StoredFileRepository storedFileRepository;
    @Mock private StorageBrowserRegistry registry;
    @Mock private OpenAppService openAppService;
    @Mock private StoredFileService storedFileService;
    @Mock private ObjectProvider<MultipartUploadService> multipartProvider;
    @Mock private MultipartUploadService multipartUploadService;
    @Mock private CdnPreviewLinkService cdnPreviewLinkService;
    @Mock private ShareLinkService shareLinkService;
    @Mock private StorageBrowserService ossSvc;
    @Mock private StorageBrowserService minioSvc;

    private OpenFileService service;
    private OpenApp app;

    @BeforeEach
    void setUp() {
        MinioProperties minioProperties = new MinioProperties();
        minioProperties.setPrefix("minio-prefix");
        OssProperties ossProperties = new OssProperties();
        ossProperties.setPrefix("oss-prefix");
        service = new OpenFileService(storedFileRepository, registry, openAppService, storedFileService,
                minioProperties, ossProperties, multipartProvider, cdnPreviewLinkService, shareLinkService);

        app = new OpenApp();
        app.setAllowedContentTypes("image/*,audio/*,video/*,application/pdf,application/octet-stream");
        app.setId(7L);
        app.setAppName("crm");

        when(ossSvc.sourceId()).thenReturn("oss");
        when(minioSvc.sourceId()).thenReturn("minio");
        when(registry.get("oss")).thenReturn(ossSvc);
        when(registry.get("minio")).thenReturn(minioSvc);
        when(registry.get("bad")).thenThrow(new IllegalArgumentException("未知或未启用的数据源: bad"));
        when(openAppService.ensureFolderChain(anyList())).thenReturn(42L);
        when(storedFileService.resolveFolderPath(42L)).thenReturn("开放应用/crm/avatars");
        lenient().when(multipartProvider.getIfAvailable()).thenReturn(multipartUploadService);
    }

    // ===== 数据源路由（请求 source > 应用 defaultSource > 兜底 oss） =====

    @Test
    void appDefaultSourceUsedWhenRequestOmitted() {
        app.setDefaultSource("minio");
        assertThat(service.resolveSource(null, app)).isEqualTo("minio");
        assertThat(service.resolveSource("", app)).isEqualTo("minio");
        assertThat(service.resolveSource("   ", app)).isEqualTo("minio");
    }

    @Test
    void fallsBackToOssWhenNeitherConfigured() {
        assertThat(app.getDefaultSource()).isNull();
        assertThat(service.resolveSource(null, app)).isEqualTo("oss");
    }

    @Test
    void explicitSourceOverridesAppDefault() {
        app.setDefaultSource("minio");
        assertThat(service.resolveSource("oss", app)).isEqualTo("oss");
    }

    @Test
    void unknownSourceRejected() {
        assertThatThrownBy(() -> service.resolveSource("bad", app))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("未知或未启用");
    }

    @Test
    void appDefaultSourceMustBeEnabled() {
        app.setDefaultSource("bad");
        assertThatThrownBy(() -> service.resolveSource(null, app))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("未知或未启用");
    }

    // ===== 简单上传 =====

    @Test
    void initUploadCreatesUploadingNodeWithAppOwnership() {
        when(ossSvc.presignedPutUrl(anyString(), anyLong(), anyString())).thenReturn("https://oss/put");
        java.util.concurrent.atomic.AtomicReference<StoredFile> savedRef = new java.util.concurrent.atomic.AtomicReference<>();
        when(storedFileRepository.save(any())).thenAnswer(inv -> {
            StoredFile f = inv.getArgument(0);
            f.setId(99L);
            savedRef.set(f);
            return f;
        });

        OpenFileService.UploadInitResult r =
                service.initUpload(app, "report.pdf", "application/pdf", 100L, "avatars", "oss");

        assertThat(r.source()).isEqualTo("oss");
        assertThat(r.putUrl()).isEqualTo("https://oss/put");
        assertThat(r.fileId()).isEqualTo(99L);
        assertThat(r.contentType()).isEqualTo("application/pdf");
        assertThat(r.storageKey()).startsWith("oss-prefix/开放应用/crm/avatars/").endsWith("/report.pdf");
        assertThat(savedRef.get()).isNotNull();
        assertThat(savedRef.get().getOpenAppId()).isEqualTo(7L);
        assertThat(savedRef.get().getStatus()).isEqualTo(StoredFile.STATUS_UPLOADING);
    }

    @Test
    void initUploadInfersPreviewableContentTypeFromFilename() {
        when(ossSvc.presignedPutUrl(anyString(), anyLong(), eq("image/png")))
                .thenReturn("https://oss/put");
        when(storedFileRepository.save(any())).thenAnswer(inv -> {
            StoredFile f = inv.getArgument(0);
            f.setId(100L);
            return f;
        });

        OpenFileService.UploadInitResult result =
                service.initUpload(app, "cover.PNG", "application/octet-stream", 100L, "avatars", "oss");

        assertThat(result.contentType()).isEqualTo("image/png");
        verify(ossSvc).presignedPutUrl(anyString(), anyLong(), eq("image/png"));
    }

    @Test
    void openApiDurationFieldsSerializeAsExpiresInForSdkContract() throws Exception {
        ObjectMapper mapper = new ObjectMapper();

        assertThat(mapper.writeValueAsString(new OpenFileService.UploadInitResult(
                "key", "minio", "https://put", 600, 1L, "image/png")))
                .contains("\"expiresIn\":600")
                .contains("\"contentType\":\"image/png\"")
                .doesNotContain("expireSeconds");
        assertThat(mapper.writeValueAsString(new OpenFileService.DownloadLinkResult("https://get", 300)))
                .contains("\"expiresIn\":300")
                .doesNotContain("expireSeconds");
    }

    @Test
    void illegalPathSegmentRejected() {
        assertThatThrownBy(() -> service.initUpload(app, "a.pdf", "application/pdf", 100L, "../etc", "oss"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void completeUploadBackfillsSizeFromStat() {
        StoredFile f = new StoredFile();
        f.setId(99L);
        f.setOpenAppId(7L);
        f.setName("report.pdf");
        f.setContentType("application/pdf");
        f.setType(StoredFile.TYPE_FILE);
        f.setStatus(StoredFile.STATUS_UPLOADING);
        when(storedFileRepository.findByStorageKeyAndStatus("k1", StoredFile.STATUS_UPLOADING))
                .thenReturn(Optional.of(f));
        when(ossSvc.stat("k1")).thenReturn(new StorageBrowserService.Entry(
                "report.pdf", 1234L, new Date(), "k1", "application/pdf"));

        OpenFileService.UploadCompleteResult r = service.completeUpload(app, "k1", "oss");

        assertThat(r.fileId()).isEqualTo(99L);
        assertThat(r.size()).isEqualTo(1234L);
        assertThat(f.getStatus()).isEqualTo(StoredFile.STATUS_UPLOADED);
    }

    @Test
    void completeUploadRejectedWhenObjectMissing() {
        StoredFile f = new StoredFile();
        f.setId(99L);
        f.setOpenAppId(7L);
        f.setType(StoredFile.TYPE_FILE);
        when(storedFileRepository.findByStorageKeyAndStatus("k1", StoredFile.STATUS_UPLOADING))
                .thenReturn(Optional.of(f));
        when(ossSvc.stat("k1")).thenReturn(null);

        assertThatThrownBy(() -> service.completeUpload(app, "k1", "oss"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("对象尚未上传");
    }

    @Test
    void completeUploadRejectedForOtherAppsFile() {
        StoredFile f = new StoredFile();
        f.setId(99L);
        f.setOpenAppId(8L); // 其他应用
        f.setType(StoredFile.TYPE_FILE);
        when(storedFileRepository.findByStorageKeyAndStatus("k1", StoredFile.STATUS_UPLOADING))
                .thenReturn(Optional.of(f));

        assertThatThrownBy(() -> service.completeUpload(app, "k1", "oss"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("其他应用");
    }

    @Test
    void initRequiresSizeAndRejectsInvalidSizeBeforeSigning() {
        app.setMaxUploadBytes(100);
        assertThatThrownBy(() -> service.initUpload(app, "a.pdf", "application/pdf", null, null, "oss"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("size");
        for (long size : new long[]{0, -1, 101}) {
            assertThatThrownBy(() -> service.initUpload(app, "a.pdf", "application/pdf", size, null, "oss"))
                    .isInstanceOf(ResponseStatusException.class);
        }
        verify(ossSvc, never()).presignedPutUrl(anyString(), anyLong(), anyString());
        verify(storedFileRepository, never()).save(any());
    }

    @Test
    void completeRejectsActualSizeDeletesObjectAndMarksFailed() {
        app.setMaxUploadBytes(100);
        StoredFile file = appFile(99, 7L, StoredFile.STATUS_UPLOADING);
        when(storedFileRepository.findByStorageKeyAndStatus("key", StoredFile.STATUS_UPLOADING)).thenReturn(Optional.of(file));
        for (long actualSize : new long[]{0, 101}) {
            when(ossSvc.stat("key")).thenReturn(new StorageBrowserService.Entry("a.pdf", actualSize, new Date(), "key", "application/pdf"));
            assertThatThrownBy(() -> service.completeUpload(app, "key", "oss"))
                    .isInstanceOf(ResponseStatusException.class)
                    .satisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode()).isEqualTo(HttpStatus.PAYLOAD_TOO_LARGE));
            assertThat(file.getStatus()).isEqualTo(StoredFile.STATUS_FAILED);
            assertThat(file.getSize()).isEqualTo(actualSize);
        }
        verify(ossSvc, times(2)).delete("key");
        verify(storedFileRepository, times(2)).save(file);
    }

    @Test
    void deleteFailureIsReportedAndFileRemainsFailed() {
        app.setMaxUploadBytes(100);
        StoredFile file = appFile(99, 7L, StoredFile.STATUS_UPLOADING);
        when(storedFileRepository.findByStorageKeyAndStatus("key", StoredFile.STATUS_UPLOADING)).thenReturn(Optional.of(file));
        when(ossSvc.stat("key")).thenReturn(new StorageBrowserService.Entry("a.pdf", 101, new Date(), "key", "application/pdf"));
        doThrow(new IllegalStateException("storage unavailable")).when(ossSvc).delete("key");
        assertThatThrownBy(() -> service.completeUpload(app, "key", "oss"))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY));
        assertThat(file.getStatus()).isEqualTo(StoredFile.STATUS_FAILED);
        verify(storedFileRepository).save(file);
    }

    @Test
    void multipartRejectsActualSizeAndMarksBothRecordsFailed() {
        app.setMaxUploadBytes(100);
        String scoped = MultipartUploadService.scopedContentMd5("open-app", 7L, "md5");
        when(multipartUploadService.complete(scoped, List.of())).thenReturn(new MultipartUploadService.CompleteResult("key", 99L));
        StoredFile file = appFile(99, 7L, StoredFile.STATUS_UPLOADED);
        when(storedFileRepository.findById(99L)).thenReturn(Optional.of(file));
        when(minioSvc.stat("key")).thenReturn(new StorageBrowserService.Entry("a.pdf", 101, new Date(), "key", "application/pdf"));
        assertThatThrownBy(() -> service.multipartComplete(app, "md5", List.of()))
                .isInstanceOf(ResponseStatusException.class);
        assertThat(file.getStatus()).isEqualTo(StoredFile.STATUS_FAILED);
        verify(minioSvc).delete("key");
        verify(multipartUploadService).markFailed(scoped);
        verify(storedFileRepository).save(file);
    }

    @Test
    void completeUsesTypeAcceptedAtInitEvenIfAppTypePolicyChanged() {
        app.setAllowedContentTypes("image/*");
        StoredFile file = appFile(99, 7L, StoredFile.STATUS_UPLOADING);
        file.setContentType("application/pdf");
        when(storedFileRepository.findByStorageKeyAndStatus("key", StoredFile.STATUS_UPLOADING)).thenReturn(Optional.of(file));
        when(ossSvc.stat("key")).thenReturn(new StorageBrowserService.Entry("a.pdf", 100, new Date(), "key", "application/pdf"));
        assertThat(service.completeUpload(app, "key", "oss").size()).isEqualTo(100);
        verify(ossSvc, never()).delete(anyString());
    }

    @Test
    void rejectedCompletionCommitsFailureThroughSpringTransactionInterceptor() {
        app.setMaxUploadBytes(100);
        StoredFile file = appFile(99, 7L, StoredFile.STATUS_UPLOADING);
        when(storedFileRepository.findByStorageKeyAndStatus("key", StoredFile.STATUS_UPLOADING)).thenReturn(Optional.of(file));
        when(ossSvc.stat("key")).thenReturn(new StorageBrowserService.Entry("a.pdf", 101, new Date(), "key", "application/pdf"));
        var manager = org.mockito.Mockito.mock(org.springframework.transaction.PlatformTransactionManager.class);
        var status = new org.springframework.transaction.support.SimpleTransactionStatus();
        when(manager.getTransaction(any())).thenReturn(status);
        var factory = new org.springframework.aop.framework.ProxyFactory(service);
        factory.setProxyTargetClass(true);
        factory.addAdvice(new org.springframework.transaction.interceptor.TransactionInterceptor(manager,
                new org.springframework.transaction.annotation.AnnotationTransactionAttributeSource()));
        OpenFileService transactional = (OpenFileService) factory.getProxy();

        assertThatThrownBy(() -> transactional.completeUpload(app, "key", "oss"))
                .isInstanceOf(ResponseStatusException.class);
        verify(manager).commit(status);
        verify(manager, never()).rollback(any());
        assertThat(file.getStatus()).isEqualTo(StoredFile.STATUS_FAILED);
    }

    @Test
    void rejectedMultipartCompletionCommitsFailureThroughSpringTransactionInterceptor() {
        app.setMaxUploadBytes(100);
        String scoped = MultipartUploadService.scopedContentMd5("open-app", 7L, "md5");
        when(multipartUploadService.complete(scoped, List.of())).thenReturn(new MultipartUploadService.CompleteResult("key", 99L));
        StoredFile file = appFile(99, 7L, StoredFile.STATUS_UPLOADED);
        when(storedFileRepository.findById(99L)).thenReturn(Optional.of(file));
        when(minioSvc.stat("key")).thenReturn(new StorageBrowserService.Entry("a.pdf", 101, new Date(), "key", "application/pdf"));
        var manager = org.mockito.Mockito.mock(org.springframework.transaction.PlatformTransactionManager.class);
        var status = new org.springframework.transaction.support.SimpleTransactionStatus();
        when(manager.getTransaction(any())).thenReturn(status);
        var factory = new org.springframework.aop.framework.ProxyFactory(service);
        factory.setProxyTargetClass(true);
        factory.addAdvice(new org.springframework.transaction.interceptor.TransactionInterceptor(manager,
                new org.springframework.transaction.annotation.AnnotationTransactionAttributeSource()));
        OpenFileService transactional = (OpenFileService) factory.getProxy();

        assertThatThrownBy(() -> transactional.multipartComplete(app, "md5", List.of()))
                .isInstanceOf(ResponseStatusException.class);
        verify(manager).commit(status);
        verify(manager, never()).rollback(any());
        verify(multipartUploadService).markFailed(scoped);
        assertThat(file.getStatus()).isEqualTo(StoredFile.STATUS_FAILED);
    }

    // ===== 分享链接 =====

    private StoredFile appFile(long id, Long openAppId, String status) {
        StoredFile f = new StoredFile();
        f.setId(id);
        f.setOpenAppId(openAppId);
        f.setType(StoredFile.TYPE_FILE);
        f.setStatus(status);
        f.setOriginalName("docs/report.pdf");
        return f;
    }

    @Test
    void shareLinkCreatesFileSetForOwnFileWithOriginalNameByDefault() {
        when(storedFileRepository.findById(5L))
                .thenReturn(Optional.of(appFile(5L, 7L, StoredFile.STATUS_UPLOADED)));
        when(shareLinkService.createFileSet(List.of(5L), null, "report.pdf"))
                .thenReturn(new ShareLinkService.CreatedShare("abc", null));

        ShareLinkService.CreatedShare share = service.shareLink(app, 5L, null, " ");

        assertThat(share.code()).isEqualTo("abc");
        assertThat(share.expireAt()).isNull();
    }

    @Test
    void shareLinkPassesExpireAndCustomFilename() {
        when(storedFileRepository.findById(5L))
                .thenReturn(Optional.of(appFile(5L, 7L, StoredFile.STATUS_UPLOADED)));
        when(shareLinkService.createFileSet(List.of(5L), 3600L, "季度报告.pdf"))
                .thenReturn(new ShareLinkService.CreatedShare("abc", 123L));

        assertThat(service.shareLink(app, 5L, 3600L, "季度报告.pdf").expireAt()).isEqualTo(123L);
    }

    @Test
    void shareLinkRejectsOtherAppsMissingOrUploadingFileAs404() {
        when(storedFileRepository.findById(5L))
                .thenReturn(Optional.of(appFile(5L, 8L, StoredFile.STATUS_UPLOADED)));
        when(storedFileRepository.findById(6L))
                .thenReturn(Optional.of(appFile(6L, 7L, StoredFile.STATUS_UPLOADING)));
        when(storedFileRepository.findById(404L)).thenReturn(Optional.empty());

        for (Long id : List.of(5L, 6L, 404L)) {
            assertThatThrownBy(() -> service.shareLink(app, id, null, null))
                    .isInstanceOf(ResponseStatusException.class)
                    .satisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode())
                            .isEqualTo(HttpStatus.NOT_FOUND));
        }
        verify(shareLinkService, never()).createFileSet(anyList(), any(), any());
    }

    @Test
    void shareLinkValidatesArguments() {
        assertThatThrownBy(() -> service.shareLink(app, null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.shareLink(app, 5L, -1L, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // ===== 分片能力判断 =====

    @Test
    void multipartRejectedForNonMinioSource() {
        assertThatThrownBy(() -> service.multipartInit(app, "big.bin", null, 100L, 20, "md5", null, "oss"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("不支持分片上传");
    }

    @Test
    void multipartRejectedWhenServiceUnavailable() {
        when(multipartProvider.getIfAvailable()).thenReturn(null);
        assertThatThrownBy(() -> service.multipartInit(app, "big.bin", null, 100L, 20, "md5", null, "minio"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("不支持分片上传");
    }

    @Test
    void multipartInitAttributesStoredFileToApp() {
        MultipartUploadService.InitResult init = new MultipartUploadService.InitResult(
                "uid", "chunkPrefix", "minio-prefix/x", 10, 55L, List.of(), false);
        when(multipartUploadService.init(any(), any(), any(), anyLong(), anyInt(), any(), any()))
                .thenReturn(init);
        StoredFile f = new StoredFile();
        f.setId(55L);
        f.setContentType("application/octet-stream");
        f.setSize(100L);
        when(storedFileRepository.findById(55L)).thenReturn(Optional.of(f));

        MultipartUploadService.InitResult r = service.multipartInit(app, "big.bin", null, 100L, 10, "md5", null, "minio");

        assertThat(r.storedFileId).isEqualTo(55L);
        assertThat(f.getOpenAppId()).isEqualTo(7L);
        verify(multipartUploadService).init(any(), any(), any(), anyLong(), anyInt(),
                eq(MultipartUploadService.scopedContentMd5("open-app", 7L, "md5")), any());
    }

    @Test
    void multipartInitNeverReassignsAnotherAppsUpload() {
        MultipartUploadService.InitResult init = new MultipartUploadService.InitResult(
                "uid", "chunkPrefix", "minio-prefix/x", 10, 55L, List.of(), false);
        when(multipartUploadService.init(any(), any(), any(), anyLong(), anyInt(), any(), any()))
                .thenReturn(init);
        StoredFile f = new StoredFile();
        f.setId(55L);
        f.setContentType("application/octet-stream");
        f.setSize(100L);
        f.setOpenAppId(8L);
        when(storedFileRepository.findById(55L)).thenReturn(Optional.of(f));

        assertThatThrownBy(() -> service.multipartInit(
                app, "big.bin", null, 100L, 10, "same-md5", null, "minio"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("其他应用");
        assertThat(f.getOpenAppId()).isEqualTo(8L);
        verify(storedFileRepository, never()).save(f);
    }

    @Test
    void multipartSignChecksAppOwnershipBeforeIssuingUrl() {
        doThrow(new IllegalArgumentException("无权操作其他应用的上传"))
                .when(multipartUploadService).requireOpenAppOwner(anyString(), eq(7L));

        assertThatThrownBy(() -> service.multipartSign(app, "same-md5", 0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("其他应用");
        verify(multipartUploadService, never()).sign(anyString(), anyInt());
    }

    @Test
    void multipartCompleteChecksAppOwnershipBeforeMutatingStorage() {
        doThrow(new IllegalArgumentException("无权操作其他应用的上传"))
                .when(multipartUploadService).requireOpenAppOwner(anyString(), eq(7L));

        assertThatThrownBy(() -> service.multipartComplete(app, "same-md5", List.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("其他应用");
        verify(multipartUploadService, never()).complete(anyString(), anyList());
    }

    // ===== 下载链接 =====

    @Test
    void downloadLinkByFileId() {
        StoredFile f = new StoredFile();
        f.setId(99L);
        f.setOpenAppId(7L);
        f.setType(StoredFile.TYPE_FILE);
        f.setStorageSource("oss");
        f.setStorageKey("k1");
        f.setOriginalName("report.pdf");
        when(storedFileRepository.findById(99L)).thenReturn(Optional.of(f));
        when(ossSvc.downloadUrl("k1", true, 300, "report.pdf")).thenReturn("https://dl");

        OpenFileService.DownloadLinkResult r = service.downloadLink(app, 99L, null, null, null, null);
        assertThat(r.url()).isEqualTo("https://dl");
        assertThat(r.expiresIn()).isEqualTo(300);
    }

    @Test
    void downloadLinkExpiresInClamped() {
        StoredFile f = ownedFile();
        when(storedFileRepository.findById(99L)).thenReturn(Optional.of(f));
        when(ossSvc.downloadUrl(anyString(), anyBoolean(), anyLong(), any())).thenReturn("https://dl");

        assertThat(service.downloadLink(app, 99L, null, null, null, 99999L).expiresIn()).isEqualTo(3600);
        assertThat(service.downloadLink(app, 99L, null, null, null, 1L).expiresIn()).isEqualTo(60);
    }

    @Test
    void downloadLinkByStorageKeyRequiresOwnership() {
        StoredFile f = ownedFile();
        when(storedFileRepository.findFirstByStorageKeyOrderByIdDesc("k1")).thenReturn(Optional.of(f));
        when(ossSvc.downloadUrl(anyString(), anyBoolean(), anyLong(), any())).thenReturn("https://dl");

        assertThat(service.downloadLink(app, null, "k1", "oss", null, null).url()).isEqualTo("https://dl");

        f.setOpenAppId(8L); // 其他应用的文件 → 404 不泄露存在性
        assertThatThrownBy(() -> service.downloadLink(app, null, "k1", "oss", null, null))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(e -> ((ResponseStatusException) e).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void downloadLinkNotFound() {
        when(storedFileRepository.findById(1L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.downloadLink(app, 1L, null, null, null, null))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(e -> ((ResponseStatusException) e).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThatThrownBy(() -> service.downloadLink(app, null, null, null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void cdnLinkDefaultsToPermanentAndReturnsMediaMetadata() {
        when(cdnPreviewLinkService.createForOpenApp(99L, 0L, 7L))
                .thenReturn(new CdnPreviewLinkService.CreatedLink("cdn-token", null, "image/png"));

        OpenFileService.CdnLinkResult result = service.cdnLink(app, 99L, null);

        assertThat(result.token()).isEqualTo("cdn-token");
        assertThat(result.expiresIn()).isZero();
        assertThat(result.permanent()).isTrue();
        assertThat(result.contentType()).isEqualTo("image/png");
    }

    @Test
    void cdnLinkPassesFiniteExpiryToMediaLinkService() {
        when(cdnPreviewLinkService.createForOpenApp(99L, 900L, 7L))
                .thenReturn(new CdnPreviewLinkService.CreatedLink("cdn-token", java.time.Instant.now().plusSeconds(900), "video/mp4"));

        OpenFileService.CdnLinkResult result = service.cdnLink(app, 99L, 900L);

        assertThat(result.expiresIn()).isEqualTo(900L);
        assertThat(result.permanent()).isFalse();
        verify(cdnPreviewLinkService).createForOpenApp(99L, 900L, 7L);
    }

    private StoredFile ownedFile() {
        StoredFile f = new StoredFile();
        f.setId(99L);
        f.setOpenAppId(7L);
        f.setType(StoredFile.TYPE_FILE);
        f.setStorageSource("oss");
        f.setStorageKey("k1");
        f.setOriginalName("report.pdf");
        return f;
    }
}
