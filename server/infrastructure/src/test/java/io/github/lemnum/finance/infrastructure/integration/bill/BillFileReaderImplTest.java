package io.github.lemnum.finance.infrastructure.integration.bill;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.lemnum.finance.application.port.BillReadException;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import net.lingala.zip4j.ZipFile;
import net.lingala.zip4j.model.ZipParameters;
import net.lingala.zip4j.model.enums.CompressionMethod;
import net.lingala.zip4j.model.enums.EncryptionMethod;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 账单文件读取实现单测：CSV（UTF-8/GBK/引号）、加密 zip、XLSX、错误路径。 */
class BillFileReaderImplTest {

    private final BillFileReaderImpl reader = new BillFileReaderImpl();

    private static final String CSV = "交易时间,交易类型,交易对方,商品,收/支,金额(元),支付方式,当前状态,交易单号,商户单号,备注\n"
            + "2026-12-20 12:30:45,商户消费,美团,\"外卖,订单\",支出,¥38.50,零钱,支付成功,4200001,M001,\"/\"\n";

    @Test
    void readsUtf8CsvWithBomAndQuotes() {
        byte[] bom = new byte[]{(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};
        byte[] csv = CSV.getBytes(StandardCharsets.UTF_8);
        byte[] data = new byte[bom.length + csv.length];
        System.arraycopy(bom, 0, data, 0, bom.length);
        System.arraycopy(csv, 0, data, bom.length, csv.length);

        List<List<List<String>>> sheets = reader.read(data, "wechat.csv", null);
        assertThat(sheets).hasSize(1);
        assertThat(sheets.get(0)).hasSize(2);
        assertThat(sheets.get(0).get(1).get(3)).isEqualTo("外卖,订单");
        assertThat(sheets.get(0).get(1).get(1)).isEqualTo("商户消费");
    }

    @Test
    void readsGbkCsv() {
        byte[] gbk = CSV.getBytes(Charset.forName("GBK"));
        List<List<List<String>>> sheets = reader.read(gbk, "alipay.csv", null);
        assertThat(sheets.get(0).get(1).get(2)).isEqualTo("美团");
        assertThat(sheets.get(0).get(1).get(0)).isEqualTo("2026-12-20 12:30:45");
    }

    @Test
    void readsEncryptedZipAndRejectsWrongPassword(@TempDir Path dir) throws Exception {
        Path zipPath = dir.resolve("bill.zip");
        ZipParameters p = new ZipParameters();
        p.setFileNameInZip("微信支付账单(202612).csv");
        p.setEncryptFiles(true);
        p.setEncryptionMethod(EncryptionMethod.ZIP_STANDARD);
        p.setCompressionMethod(CompressionMethod.DEFLATE);
        new ZipFile(zipPath.toFile(), "123456".toCharArray())
                .addStream(new ByteArrayInputStream(CSV.getBytes(StandardCharsets.UTF_8)), p);
        byte[] bytes = Files.readAllBytes(zipPath);

        List<List<List<String>>> sheets = reader.read(bytes, "bill.zip", "123456");
        assertThat(sheets).hasSize(1);
        assertThat(sheets.get(0).get(1).get(4)).isEqualTo("支出");

        assertThatThrownBy(() -> reader.read(bytes, "bill.zip", "000000"))
                .isInstanceOf(BillReadException.class)
                .hasMessageContaining("密码");
    }

    @Test
    void readsMinimalXlsx() throws Exception {
        String shared = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<sst xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" count=\"4\" uniqueCount=\"4\">"
                + "<si><t>交易时间</t></si><si><t>收/支</t></si><si><t>金额(元)</t></si><si><t>支出</t></si></sst>";
        String sheet = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\"><sheetData>"
                + "<row r=\"1\"><c r=\"A1\" t=\"s\"><v>0</v></c><c r=\"B1\" t=\"s\"><v>1</v></c>"
                + "<c r=\"C1\" t=\"s\"><v>2</v></c></row>"
                + "<row r=\"2\"><c r=\"A2\" t=\"inlineStr\"><is><t>2026-12-20 08:00:00</t></is></c>"
                + "<c r=\"B2\" t=\"s\"><v>3</v></c><c r=\"C2\"><v>12.5</v></c></row>"
                + "</sheetData></worksheet>";
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(bos)) {
            zos.putNextEntry(new ZipEntry("xl/workbook.xml"));
            zos.write("<workbook/>".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry("xl/sharedStrings.xml"));
            zos.write(shared.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry("xl/worksheets/sheet1.xml"));
            zos.write(sheet.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }

        List<List<List<String>>> sheets = reader.read(bos.toByteArray(), "微信支付账单.xlsx", null);
        assertThat(sheets).hasSize(1);
        assertThat(sheets.get(0)).hasSize(2);
        assertThat(sheets.get(0).get(0)).containsExactly("交易时间", "收/支", "金额(元)");
        assertThat(sheets.get(0).get(1)).containsExactly("2026-12-20 08:00:00", "支出", "12.5");
    }

    @Test
    void rejectsGarbageAndEmpty() {
        assertThatThrownBy(() -> reader.read(new byte[0], "x.csv", null))
                .isInstanceOf(BillReadException.class).hasMessage("账单文件为空");
        assertThatThrownBy(() -> reader.read("not a bill".getBytes(StandardCharsets.UTF_8), "x.zip", null))
                .isInstanceOf(BillReadException.class);
    }
}
