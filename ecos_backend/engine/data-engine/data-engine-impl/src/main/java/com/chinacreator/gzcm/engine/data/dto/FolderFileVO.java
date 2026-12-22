package com.chinacreator.gzcm.engine.data.dto;

import lombok.Data;

/**
 * 文件夹数据源文件列表项（GET /unstructured/folder/files 返回）。
 * <p>只暴露相对路径/文件名/大小/修改时间，不暴露服务端绝对路径（防路径探测）。
 * <p>递归扫描时 {@link #path} 为相对根目录的路径（{@code /} 分隔），{@link #name} 恒为末段文件名；
 * 非递归（或根目录一层）时两者相同。
 */
@Data
public class FolderFileVO {

    /** 文件名（含扩展名，恒为末段） */
    private String name;

    /** 相对根目录的路径（{@code /} 分隔；非递归时与 name 相同） */
    private String path;

    /** 文件字节数 */
    private Long size;

    /** 最后修改时间（ISO-8601 字符串） */
    private String lastModified;
}
