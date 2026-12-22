package com.chinacreator.gzcm.engine.data.controller;

import com.chinacreator.gzcm.common.base.ApiResponse;
import com.chinacreator.gzcm.engine.data.datasource.entity.DataSourceEntity;
import com.chinacreator.gzcm.engine.data.dto.FolderCollectDTO;
import com.chinacreator.gzcm.engine.data.dto.FolderCollectResult;
import com.chinacreator.gzcm.engine.data.service.DataLakeResourceService;
import com.chinacreator.gzcm.engine.data.service.DataSourceRegistryService;
import com.chinacreator.gzcm.runtime.access.storage.MinioStorageService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * DatalakeController 文件夹采集路径安全单测。
 *
 * <p>递归扫描放开了子目录相对路径，本测试守护放开的边界：
 * {@code ../} 穿越必须拒绝、白名单外扩展名必须拒绝、子目录合法文件写出的对象 key 保留子目录段。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class DatalakeControllerFolderCollectTest {

    @Mock
    private MinioStorageService minioStorageService;

    @Mock
    private DataLakeResourceService dataLakeResourceService;

    @Mock
    private DataSourceRegistryService dataSourceRegistryService;

    @TempDir
    Path tmpDir;

    private DatalakeController controller;

    @BeforeEach
    void setUp() throws IOException {
        controller = new DatalakeController(minioStorageService, dataLakeResourceService, dataSourceRegistryService);
        Path sub = Files.createDirectories(tmpDir.resolve("a"));
        Files.writeString(sub.resolve("report.pdf"), "pdf bytes");
        Files.writeString(tmpDir.resolve("evil.exe"), "not allowed");
        DataSourceEntity ds = new DataSourceEntity();
        ds.setDatasourceId("fs-1");
        ds.setDatasourceType("FILESYSTEM");
        ds.setConnectionConfig("{\"rootPath\":\"" + tmpDir.toString().replace("\\", "\\\\") + "\"}");
        when(dataSourceRegistryService.getById("fs-1")).thenReturn(ds);
    }

    private FolderCollectDTO req(String... paths) {
        FolderCollectDTO dto = new FolderCollectDTO();
        dto.setDatasourceId("fs-1");
        dto.setDocId("doc-1");
        dto.setFileNames(List.of(paths));
        return dto;
    }

    @Test
    @DisplayName("路径穿越 ../ 必须被拒绝（递归放开子路径后安全边界不回退）")
    void rejectPathTraversal() {
        ApiResponse<FolderCollectResult> resp = controller.collectFolderFiles(req("../outside.pdf", "/abs.pdf"));

        assertTrue(resp.isSuccess());
        FolderCollectResult result = resp.getData();
        assertEquals(0, result.getCollected());
        assertEquals(2, result.getFailed());
        assertTrue(result.getItems().stream().allMatch(i -> "FAILED".equals(i.getStatus())));
    }

    @Test
    @DisplayName("白名单外扩展名必须被拒绝")
    void rejectDisallowedExtension() {
        ApiResponse<FolderCollectResult> resp = controller.collectFolderFiles(req("evil.exe"));

        assertEquals(1, resp.getData().getFailed());
    }

    @Test
    @DisplayName("子目录合法文件：对象 key 保留子目录段（a/report.pdf），登记带 relativePath")
    void collectNestedFileKeepsSubpathInObjectKey() {
        when(minioStorageService.putObject(anyString(), any(byte[].class), anyString()))
                .thenReturn(Map.of("status", "success"));

        ApiResponse<FolderCollectResult> resp = controller.collectFolderFiles(req("a/report.pdf"));

        FolderCollectResult result = resp.getData();
        assertEquals(1, result.getCollected(), "子目录合法文件应采集成功");
        org.mockito.Mockito.verify(minioStorageService)
                .putObject(org.mockito.ArgumentMatchers.eq("raw/unstructured/fs-1/doc-1/a/report.pdf"),
                        any(byte[].class), anyString());
        org.mockito.ArgumentCaptor<com.chinacreator.gzcm.engine.data.dto.UnstructuredRegisterDTO> captor =
                org.mockito.ArgumentCaptor.forClass(com.chinacreator.gzcm.engine.data.dto.UnstructuredRegisterDTO.class);
        org.mockito.Mockito.verify(dataLakeResourceService).registerUnstructured(captor.capture());
        assertEquals("a/report.pdf", captor.getValue().getRelativePath());
        assertEquals("report.pdf", captor.getValue().getOriginalFileName());
    }
}
