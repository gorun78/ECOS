package com.chinacreator.gzcm.engine.data.controller;

import com.chinacreator.gzcm.common.base.ApiResponse;
import com.chinacreator.gzcm.engine.data.datasource.entity.DataSourceEntity;
import com.chinacreator.gzcm.engine.data.dto.FolderFileVO;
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

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.lenient;

/**
 * DatalakeController 文件夹数据源递归扫描单测。
 *
 * <p>覆盖递归开关读取 + 递归列目录（子目录文件带相对 path）+ 非递归仅列一层，
 * 用 @TempDir 真实文件系统构造目录树，mock 两个服务依赖。
 */
@ExtendWith(MockitoExtension.class)
class DatalakeControllerFolderRecursiveTest {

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
        Files.writeString(tmpDir.resolve("root.txt"), "root file");
        Path sub = Files.createDirectory(tmpDir.resolve("sub"));
        Files.writeString(sub.resolve("nested.md"), "nested file");
        Path deep = Files.createDirectories(sub.resolve("deeper"));
        Files.writeString(deep.resolve("deep.pdf"), "deep file");
    }

    private DataSourceEntity fsDatasource(boolean recursive) {
        DataSourceEntity ds = new DataSourceEntity();
        ds.setDatasourceId("fs-1");
        ds.setDatasourceType("FILESYSTEM");
        ds.setConnectionConfig("{\"rootPath\":\"" + tmpDir.toString().replace("\\", "\\\\")
                + "\",\"recursive\":" + recursive + "}");
        return ds;
    }

    @Test
    @DisplayName("递归开关关闭：仅列根目录一层，path 与 name 相同")
    void listNonRecursiveOnlyTopLevel() {
        lenient().when(dataSourceRegistryService.getById("fs-1")).thenReturn(fsDatasource(false));

        ApiResponse<List<FolderFileVO>> resp = controller.listFolderFiles("fs-1", null);

        assertTrue(resp.isSuccess());
        List<FolderFileVO> files = resp.getData();
        assertEquals(1, files.size(), "非递归只应列根目录 1 个文件");
        assertEquals("root.txt", files.get(0).getName());
        assertEquals("root.txt", files.get(0).getPath());
    }

    @Test
    @DisplayName("递归开关开启：子目录文件一并列出，path 为相对路径且 name 仍为末段")
    void listRecursiveIncludesNested() {
        lenient().when(dataSourceRegistryService.getById("fs-1")).thenReturn(fsDatasource(true));

        ApiResponse<List<FolderFileVO>> resp = controller.listFolderFiles("fs-1", null);

        assertTrue(resp.isSuccess());
        List<FolderFileVO> files = resp.getData();
        assertEquals(3, files.size(), "递归应列出 root.txt + sub/nested.md + sub/deeper/deep.pdf");
        List<String> paths = files.stream().map(FolderFileVO::getPath).sorted().toList();
        assertEquals(List.of("root.txt", "sub/deeper/deep.pdf", "sub/nested.md"), paths);
        FolderFileVO nested = files.stream().filter(f -> "nested.md".equals(f.getName())).findFirst().orElseThrow();
        assertEquals("sub/nested.md", nested.getPath(), "name 应为末段、path 应为相对路径");
    }

    @Test
    @DisplayName("递归开关字符串形态 \"true\" 同样生效（前端历史保存口径兼容）")
    void listRecursiveStringTrue() {
        DataSourceEntity ds = fsDatasource(false);
        ds.setConnectionConfig("{\"rootPath\":\"" + tmpDir.toString().replace("\\", "\\\\")
                + "\",\"recursive\":\"true\"}");
        lenient().when(dataSourceRegistryService.getById("fs-1")).thenReturn(ds);

        ApiResponse<List<FolderFileVO>> resp = controller.listFolderFiles("fs-1", null);

        assertTrue(resp.isSuccess());
        assertEquals(3, resp.getData().size());
    }
}
