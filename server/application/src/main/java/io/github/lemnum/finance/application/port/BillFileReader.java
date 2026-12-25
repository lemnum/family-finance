package io.github.lemnum.finance.application.port;

import java.util.List;

/**
 * 账单文件读取端口：把上传的账单文件（csv / xlsx / 含加密 zip）解码成若干张二维表（每行 = 单元格文本）。
 * 只做「解包 + 解码」这类技术活；表头定位、字段归一与分类口径在 {@code ImportSupport / ImportService}。
 */
public interface BillFileReader {

    /**
     * @param content  上传文件原始字节
     * @param fileName 原始文件名（用于判断类型，可为空）
     * @param password zip 解压密码（无密码/非 zip 传 null 或空）
     * @return 每张表 = 若干行，每行 = 若干单元格文本（null 归一为空串）
     * @throws BillReadException 文件损坏、密码错误、格式不支持等
     */
    List<List<List<String>>> read(byte[] content, String fileName, String password);
}
