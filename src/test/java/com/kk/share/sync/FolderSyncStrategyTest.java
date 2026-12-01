package com.kk.share.sync;

import com.kk.share.entity.ShareLink;
import com.kk.share.entity.ShareLinkItem;
import com.kk.share.repo.ShareLinkItemRepository;
import com.kk.storage.repo.StoredFileRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class FolderSyncStrategyTest {

    @Mock private StoredFileRepository storedFileRepository;
    @Mock private ShareLinkItemRepository itemRepository;
    @InjectMocks private FolderSyncStrategy strategy;

    @Test
    void marksRootAndAllChildFilesDeletedWhenRootFolderIsDeleted() {
        ShareLink link = new ShareLink();
        link.setId(1L);
        link.setShareType(ShareLink.SHARE_TYPE_FOLDER_SYNC);
        link.setRootStoredFileId(100L);

        ShareLinkItem root = item(ShareLinkItem.KIND_FOLDER, 100L, "");
        ShareLinkItem fileA = item(ShareLinkItem.KIND_FILE, 101L, "docs");
        ShareLinkItem fileB = item(ShareLinkItem.KIND_FILE, 102L, "docs/sub");

        when(storedFileRepository.findById(100L)).thenReturn(Optional.empty());
        when(itemRepository.findByShareLinkIdAndKindAndRefId(1L, ShareLinkItem.KIND_FOLDER, 100L))
                .thenReturn(Optional.of(root));
        when(itemRepository.findByShareLinkIdOrderByRelativePath(1L)).thenReturn(List.of(root, fileA, fileB));

        strategy.sync(link);

        assertThat(root.isDeleted()).isTrue();
        assertThat(fileA.isDeleted()).isTrue();
        assertThat(fileB.isDeleted()).isTrue();
        verify(itemRepository).save(fileA);
        verify(itemRepository).save(fileB);
    }

    private ShareLinkItem item(String kind, Long refId, String relativePath) {
        ShareLinkItem it = new ShareLinkItem();
        it.setKind(kind);
        it.setRefId(refId);
        it.setRelativePath(relativePath);
        it.setDeleted(false);
        return it;
    }
}
