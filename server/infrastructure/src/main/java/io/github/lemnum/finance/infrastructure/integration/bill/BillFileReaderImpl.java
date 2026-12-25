package io.github.lemnum.finance.infrastructure.integration.bill;

import io.github.lemnum.finance.application.port.BillFileReader;
import io.github.lemnum.finance.application.port.BillReadException;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamReader;
import net.lingala.zip4j.exception.ZipException;
import net.lingala.zip4j.model.LocalFileHeader;
import org.springframework.stereotype.Component;

/**
 * 账单文件读取实现：zip（zip4j 解密，支持 ZipCrypto / AES）→ 内部 csv / xlsx；裸 csv；裸 xlsx（内置最小 StAX 解析，不引 POI）。
 * 只负责解码成二维表，不做表头定位与业务判断。
 */
@Component
public class BillFileReaderImpl implements BillFileReader {

    @Override
    public List<List<List<String>>> read(byte[] content, String fileName, String password) {
        if (content == null || content.length == 0) throw new BillReadException("账单文件为空");
        String lower = fileName == null ? "" : fileName.trim().toLowerCase(Locale.ROOT);
        try {
            if (lower.endsWith(".xls")) {
                throw new BillReadException("暂不支持旧版 .xls 文件，请重新导出 Excel（.xlsx）或 CSV 账单");
            }
            if (lower.endsWith(".xlsx")) return List.of(parseXlsx(content));
            if (isZip(content)) return readArchive(content, password);
            if (lower.endsWith(".zip")) throw new BillReadException("文件不是有效的压缩包");
            // 未知扩展名（如小程序临时文件名无后缀）按内容嗅探：非 zip 一律按文本 CSV 解码，表头匹配交给 parseSheets
            return List.of(parseCsvBytes(content));
        } catch (BillReadException e) {
            throw e;
        } catch (Exception e) {
            throw new BillReadException("账单文件解析失败：文件可能已损坏或格式不受支持", e);
        }
    }

    // ======================= zip / xlsx 分派 =======================

    private static boolean isZip(byte[] b) {
        return b.length >= 4 && b[0] == 'P' && b[1] == 'K'
                && (b[2] == 3 || b[2] == 5 || b[2] == 7) && (b[3] == 4 || b[3] == 6 || b[3] == 8);
    }

    private List<List<List<String>>> readArchive(byte[] content, String password) throws IOException {
        // xlsx 本身就是 zip：若内部含 xl/workbook.xml 则整份按 xlsx 解析
        List<String> names = listZipNames(content);
        if (names.contains("xl/workbook.xml")) return List.of(parseXlsx(content));

        char[] pw = password == null || password.isEmpty() ? null : password.toCharArray();
        List<List<List<String>>> sheets = new ArrayList<>();
        try (net.lingala.zip4j.io.inputstream.ZipInputStream zis = pw == null
                ? new net.lingala.zip4j.io.inputstream.ZipInputStream(new ByteArrayInputStream(content))
                : new net.lingala.zip4j.io.inputstream.ZipInputStream(new ByteArrayInputStream(content), pw)) {
            LocalFileHeader header;
            while ((header = zis.getNextEntry()) != null) {
                String name = header.getFileName();
                if (name == null || name.endsWith("/") || isJunkEntry(name)) continue;
                String ln = name.toLowerCase(Locale.ROOT);
                byte[] data;
                try {
                    data = zis.readAllBytes();
                } catch (IOException | RuntimeException e) {
                    throw new BillReadException("解压密码不正确或压缩包已损坏", e);
                }
                if (data.length == 0) continue;
                if (ln.endsWith(".xlsx")) {
                    sheets.add(parseXlsx(data));
                } else if (ln.endsWith(".xls")) {
                    throw new BillReadException("暂不支持旧版 .xls 文件，请重新导出 Excel（.xlsx）或 CSV 账单");
                } else if (ln.endsWith(".csv") || ln.endsWith(".txt")) {
                    sheets.add(parseCsvBytes(data));
                }
            }
        } catch (ZipException e) {
            throw new BillReadException("解压密码不正确或压缩包已损坏", e);
        }
        if (sheets.isEmpty()) throw new BillReadException("压缩包里没有找到可识别的账单文件（CSV / XLSX）");
        return sheets;
    }

    private static boolean isJunkEntry(String name) {
        String n = name.replace('\\', '/');
        String ln = n.toLowerCase(Locale.ROOT);
        return ln.startsWith("__macosx/") || ln.endsWith(".ds_store") || n.startsWith(".") || n.contains("/.");
    }

    private static List<String> listZipNames(byte[] content) {
        List<String> names = new ArrayList<>();
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(content))) {
            ZipEntry e;
            while ((e = zis.getNextEntry()) != null) {
                if (e.getName() != null) names.add(e.getName().replace('\\', '/'));
            }
        } catch (Exception ignored) {
            // 加密 zip 的本地条目名仍可读；读不出就按普通压缩包处理
        }
        return names;
    }

    // ======================= CSV =======================

    static List<List<String>> parseCsvBytes(byte[] data) {
        String text = decodeText(data);
        if (text.startsWith("\uFEFF")) text = text.substring(1);
        return parseCsv(text);
    }

    static String decodeText(byte[] data) {
        if (data.length >= 3 && (data[0] & 0xFF) == 0xEF && (data[1] & 0xFF) == 0xBB && (data[2] & 0xFF) == 0xBF) {
            return new String(data, 3, data.length - 3, StandardCharsets.UTF_8);
        }
        if (data.length >= 2 && (data[0] & 0xFF) == 0xFF && (data[1] & 0xFF) == 0xFE) {
            return new String(data, 2, data.length - 2, StandardCharsets.UTF_16LE);
        }
        if (data.length >= 2 && (data[0] & 0xFF) == 0xFE && (data[1] & 0xFF) == 0xFF) {
            return new String(data, 2, data.length - 2, StandardCharsets.UTF_16BE);
        }
        // 先按 UTF-8 严格解码，失败回退 GB18030（支付宝旧版账单是 GBK/GB2312）
        CharsetDecoder dec = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        try {
            return dec.decode(ByteBuffer.wrap(data)).toString();
        } catch (CharacterCodingException e) {
            return new String(data, Charset.forName("GB18030"));
        }
    }

    /** 逗号分隔；支持双引号包裹、"" 转义、单元格内换行与 CRLF/LF/CR 行尾。 */
    static List<List<String>> parseCsv(String text) {
        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean inQuotes = false;
        int n = text.length();
        for (int i = 0; i < n; i++) {
            char c = text.charAt(i);
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < n && text.charAt(i + 1) == '"') {
                        cell.append('"');
                        i++;
                    } else {
                        inQuotes = false;
                    }
                } else {
                    cell.append(c);
                }
            } else if (c == '"' && cell.length() == 0) {
                inQuotes = true;
            } else if (c == ',') {
                row.add(cell.toString());
                cell.setLength(0);
            } else if (c == '\r' || c == '\n') {
                if (c == '\r' && i + 1 < n && text.charAt(i + 1) == '\n') i++;
                row.add(cell.toString());
                cell.setLength(0);
                rows.add(row);
                row = new ArrayList<>();
            } else {
                cell.append(c);
            }
        }
        if (cell.length() > 0 || !row.isEmpty()) {
            row.add(cell.toString());
            rows.add(row);
        }
        return rows;
    }

    // ======================= XLSX（最小 StAX 解析） =======================

    static List<List<String>> parseXlsx(byte[] data) {
        byte[] sharedXml = null;
        byte[] sheetXml = null;
        String sheetName = null;
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(data))) {
            ZipEntry e;
            while ((e = zis.getNextEntry()) != null) {
                String name = e.getName();
                if (name == null) continue;
                if ("xl/sharedStrings.xml".equals(name)) {
                    sharedXml = readAll(zis);
                } else if (name.startsWith("xl/worksheets/sheet") && name.endsWith(".xml")) {
                    if (sheetName == null || name.compareTo(sheetName) < 0) {
                        sheetName = name;
                        sheetXml = readAll(zis);
                    }
                }
            }
        } catch (Exception e) {
            throw new BillReadException("XLSX 文件解析失败：文件可能已损坏", e);
        }
        if (sheetXml == null) throw new BillReadException("XLSX 文件里没有找到工作表");
        List<String> shared = sharedXml == null ? new ArrayList<>() : parseSharedStrings(sharedXml);
        return parseSheetXml(sheetXml, shared);
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int r;
        while ((r = in.read(buf)) > 0) out.write(buf, 0, r);
        return out.toByteArray();
    }

    private static XMLStreamReader xmlReader(byte[] xml) throws Exception {
        XMLInputFactory f = XMLInputFactory.newInstance();
        f.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        f.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        return f.createXMLStreamReader(new ByteArrayInputStream(xml));
    }

    private static List<String> parseSharedStrings(byte[] xml) {
        List<String> out = new ArrayList<>();
        try {
            XMLStreamReader r = xmlReader(xml);
            StringBuilder cur = null;
            boolean inSi = false;
            boolean inT = false;
            while (r.hasNext()) {
                int ev = r.next();
                if (ev == XMLStreamConstants.START_ELEMENT) {
                    String ln = r.getLocalName();
                    if ("si".equals(ln)) {
                        cur = new StringBuilder();
                        inSi = true;
                    } else if ("t".equals(ln) && inSi) {
                        inT = true;
                    }
                } else if (ev == XMLStreamConstants.CHARACTERS || ev == XMLStreamConstants.CDATA) {
                    if (inT && cur != null) cur.append(r.getText());
                } else if (ev == XMLStreamConstants.END_ELEMENT) {
                    String ln = r.getLocalName();
                    if ("t".equals(ln)) inT = false;
                    else if ("si".equals(ln)) {
                        out.add(cur == null ? "" : cur.toString());
                        cur = null;
                        inSi = false;
                    }
                }
            }
            r.close();
        } catch (Exception e) {
            throw new BillReadException("XLSX 文件解析失败：共享字符串损坏", e);
        }
        return out;
    }

    private static List<List<String>> parseSheetXml(byte[] xml, List<String> shared) {
        List<List<String>> rows = new ArrayList<>();
        try {
            XMLStreamReader r = xmlReader(xml);
            Map<Integer, String> rowCells = null;
            int maxCol = -1;
            int curCol = -1;
            String cellType = null;
            StringBuilder val = null;
            StringBuilder inline = null;
            boolean inV = false;
            boolean inIs = false;
            boolean inInlineT = false;
            while (r.hasNext()) {
                int ev = r.next();
                if (ev == XMLStreamConstants.START_ELEMENT) {
                    String ln = r.getLocalName();
                    switch (ln) {
                        case "row" -> {
                            rowCells = new HashMap<>();
                            maxCol = -1;
                        }
                        case "c" -> {
                            String ref = r.getAttributeValue(null, "r");
                            curCol = ref != null ? colIndex(ref) : maxCol + 1;
                            cellType = r.getAttributeValue(null, "t");
                            val = new StringBuilder();
                            inline = null;
                        }
                        case "v" -> inV = true;
                        case "is" -> inIs = true;
                        case "t" -> {
                            if (inIs) {
                                inInlineT = true;
                                if (inline == null) inline = new StringBuilder();
                            }
                        }
                        default -> { }
                    }
                } else if (ev == XMLStreamConstants.CHARACTERS || ev == XMLStreamConstants.CDATA) {
                    if (inV && val != null) val.append(r.getText());
                    else if (inInlineT && inline != null) inline.append(r.getText());
                } else if (ev == XMLStreamConstants.END_ELEMENT) {
                    String ln = r.getLocalName();
                    switch (ln) {
                        case "v" -> inV = false;
                        case "t" -> inInlineT = false;
                        case "is" -> inIs = false;
                        case "c" -> {
                            String text;
                            if ("s".equals(cellType)) {
                                int idx = parseIntSafe(val == null ? "" : val.toString(), -1);
                                text = idx >= 0 && idx < shared.size() ? shared.get(idx) : "";
                            } else if ("inlineStr".equals(cellType)) {
                                text = inline == null ? "" : inline.toString();
                            } else if ("b".equals(cellType)) {
                                text = "1".equals((val == null ? "" : val.toString()).trim()) ? "TRUE" : "FALSE";
                            } else {
                                text = val == null ? "" : val.toString();
                            }
                            if (rowCells != null && curCol >= 0) {
                                rowCells.put(curCol, text);
                                if (curCol > maxCol) maxCol = curCol;
                            }
                        }
                        case "row" -> {
                            if (rowCells != null) {
                                List<String> cells = new ArrayList<>(maxCol + 1);
                                for (int i = 0; i <= maxCol; i++) cells.add(rowCells.getOrDefault(i, ""));
                                rows.add(cells);
                            }
                            rowCells = null;
                        }
                        default -> { }
                    }
                }
            }
            r.close();
        } catch (Exception e) {
            throw new BillReadException("XLSX 文件解析失败：工作表损坏", e);
        }
        return rows;
    }

    private static int parseIntSafe(String s, int def) {
        try {
            return Integer.parseInt(s.trim());
        } catch (Exception e) {
            return def;
        }
    }

    /** 单元格引用「AB12」→ 0 基列号。 */
    private static int colIndex(String ref) {
        int col = 0;
        boolean any = false;
        for (int i = 0; i < ref.length(); i++) {
            char c = ref.charAt(i);
            if (c >= 'A' && c <= 'Z') {
                col = col * 26 + (c - 'A' + 1);
                any = true;
            } else if (c >= 'a' && c <= 'z') {
                col = col * 26 + (c - 'a' + 1);
                any = true;
            } else {
                break;
            }
        }
        return any ? col - 1 : -1;
    }
}
