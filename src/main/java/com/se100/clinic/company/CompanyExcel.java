package com.se100.clinic.company;

import com.se100.clinic.company.CompanyDtos.ImportRequest;
import com.se100.clinic.shared.error.BusinessException;
import com.se100.clinic.shared.error.FieldViolation;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipInputStream;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.util.CellRangeAddressList;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

/** The employee list as an .xlsx file: the same columns and rules as the CSV. */
@Component
class CompanyExcel {
  /** An .xlsx file is a zip; 2 MiB of it must not unpack into gigabytes in memory. */
  private static final long MAX_UNZIPPED_BYTES = 20L * 1024 * 1024;

  private static final int MAX_EMPLOYEES = 500;
  private static final int BIRTH_DATE = CompanyCsv.HEADER.indexOf("dateOfBirth");
  private static final int PHONE = CompanyCsv.HEADER.indexOf("phone");
  private static final int IDENTITY_NUMBER = CompanyCsv.HEADER.indexOf("identityNumber");
  private static final DateTimeFormatter VIETNAMESE_DATE = DateTimeFormatter.ofPattern("d/M/uuuu");

  /** Columns Excel must keep as typed, or it drops leading zeros and reorders dates. */
  private static final List<String> TEXT_COLUMNS =
      List.of("employeeCode", "dateOfBirth", "phone", "identityNumber");

  private static final List<String> GUIDE =
      List.of(
          "employeeCode: mã nhân viên trong công ty, không trùng nhau",
          "fullName: họ và tên",
          "dateOfBirth: ngày sinh, dạng ngày/tháng/năm, ví dụ 25/12/1990",
          "gender: MALE (nam), FEMALE (nữ) hoặc OTHER",
          "phone: số điện thoại",
          "contactEmail: email, có thể bỏ trống",
          "address: địa chỉ",
          "identityType: CCCD, CMND hoặc PASSPORT",
          "identityNumber: số giấy tờ",
          "identityIssuer: nơi cấp",
          "Không đổi dòng tiêu đề. Tối đa 500 nhân viên, không để dòng trống ở giữa.");

  private final CompanyCsv csv;

  CompanyExcel(CompanyCsv csv) {
    this.csv = csv;
  }

  /** True for a zip container, which is what an .xlsx file is. */
  static boolean looksLikeExcel(MultipartFile file) {
    try (var stream = file.getInputStream()) {
      byte[] start = stream.readNBytes(4);
      return start.length == 4
          && start[0] == 'P'
          && start[1] == 'K'
          && start[2] == 3
          && start[3] == 4;
    } catch (IOException e) {
      return false;
    }
  }

  byte[] template() {
    try (var book = new XSSFWorkbook();
        var out = new ByteArrayOutputStream()) {
      XSSFSheet sheet = book.createSheet("Nhân viên");
      var text = book.createCellStyle();
      text.setDataFormat(book.createDataFormat().getFormat("@"));
      var bold = book.createFont();
      bold.setBold(true);
      var heading = book.createCellStyle();
      heading.setFont(bold);
      Row header = sheet.createRow(0);
      for (int column = 0; column < CompanyCsv.HEADER.size(); column++) {
        String name = CompanyCsv.HEADER.get(column);
        if (TEXT_COLUMNS.contains(name)) {
          sheet.setDefaultColumnStyle(column, text);
        }
        sheet.setColumnWidth(column, 22 * 256);
        Cell cell = header.createCell(column);
        cell.setCellValue(name);
        cell.setCellStyle(heading);
      }
      sheet.createFreezePane(0, 1);
      choices(sheet, "gender", "MALE", "FEMALE", "OTHER");
      choices(sheet, "identityType", "CCCD", "CMND", "PASSPORT");

      XSSFSheet guide = book.createSheet("Hướng dẫn");
      for (int i = 0; i < GUIDE.size(); i++) {
        guide.createRow(i).createCell(0).setCellValue(GUIDE.get(i));
      }
      guide.setColumnWidth(0, 80 * 256);
      book.write(out);
      return out.toByteArray();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static void choices(XSSFSheet sheet, String column, String... values) {
    int index = CompanyCsv.HEADER.indexOf(column);
    var helper = sheet.getDataValidationHelper();
    var validation =
        helper.createValidation(
            helper.createExplicitListConstraint(values),
            new CellRangeAddressList(1, MAX_EMPLOYEES, index, index));
    validation.setShowErrorBox(true);
    sheet.addValidationData(validation);
  }

  ImportRequest read(MultipartFile file) {
    if (file.isEmpty() || file.getSize() > CompanyCsv.MAX_BYTES) {
      throw error("file", "Tệp phải có dữ liệu và không quá 2 MiB");
    }
    byte[] bytes;
    try {
      bytes = file.getBytes();
      requireSmallWhenUnzipped(bytes);
    } catch (IOException e) {
      throw unreadable();
    }
    try (var book = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
      return csv.toRequest(records(book.getSheetAt(0)));
    } catch (BusinessException e) {
      throw e;
    } catch (IOException | RuntimeException e) {
      throw unreadable();
    }
  }

  private static void requireSmallWhenUnzipped(byte[] bytes) throws IOException {
    try (var zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
      byte[] buffer = new byte[8192];
      long total = 0;
      while (zip.getNextEntry() != null) {
        for (int read; (read = zip.read(buffer)) > 0; ) {
          total += read;
          if (total > MAX_UNZIPPED_BYTES) {
            throw error("file", "Tệp Excel quá lớn khi giải nén");
          }
        }
      }
    }
  }

  private static List<List<String>> records(org.apache.poi.ss.usermodel.Sheet sheet) {
    DataFormatter formatter = new DataFormatter(Locale.ROOT);
    int last = 0;
    for (Row row : sheet) {
      if (!isBlank(row, formatter)) {
        last = Math.max(last, row.getRowNum());
      }
    }
    if (last > MAX_EMPLOYEES) {
      throw error("file", "Mỗi file tối đa 500 nhân viên");
    }
    List<List<String>> records = new ArrayList<>();
    List<FieldViolation> errors = new ArrayList<>();
    for (int i = 0; i <= last; i++) {
      Row row = sheet.getRow(i);
      if (row == null || isBlank(row, formatter)) {
        if (i == 0) {
          throw error("file", "Dòng tiêu đề phải đúng mẫu tải về");
        }
        errors.add(new FieldViolation("employees[" + (i - 1) + "]", "Dòng trống giữa danh sách"));
        continue;
      }
      List<String> record = new ArrayList<>();
      for (int column = 0; column < CompanyCsv.HEADER.size(); column++) {
        record.add(value(row.getCell(column), i, column, formatter, errors));
      }
      records.add(record);
    }
    if (!errors.isEmpty()) {
      throw new BusinessException(
          CompanyErrorCode.CORPORATE_IMPORT_INVALID,
          "Tệp có dòng không hợp lệ; chưa ghi dữ liệu",
          errors);
    }
    return records;
  }

  private static String value(
      Cell cell, int row, int column, DataFormatter formatter, List<FieldViolation> errors) {
    if (cell == null) {
      return "";
    }
    String field = "employees[" + (row - 1) + "].patient." + CompanyCsv.HEADER.get(column);
    if (cell.getCellType() == CellType.FORMULA) {
      errors.add(new FieldViolation(field, "Không dùng công thức, hãy dán giá trị"));
      return "";
    }
    if (cell.getCellType() == CellType.NUMERIC) {
      if (row > 0 && column == BIRTH_DATE && DateUtil.isCellDateFormatted(cell)) {
        return cell.getLocalDateTimeCellValue().toLocalDate().toString();
      }
      String shown = formatter.formatCellValue(cell);
      if ((column == PHONE || column == IDENTITY_NUMBER) && !shown.startsWith("0")) {
        errors.add(
            new FieldViolation(
                field, "Ô đang là số nên có thể mất số 0 ở đầu; đổi định dạng ô sang Text"));
      }
      return shown;
    }
    String text = formatter.formatCellValue(cell).strip();
    if (row > 0 && column == BIRTH_DATE && text.contains("/")) {
      try {
        return LocalDate.parse(text, VIETNAMESE_DATE).toString();
      } catch (DateTimeParseException e) {
        return text;
      }
    }
    return text;
  }

  private static boolean isBlank(Row row, DataFormatter formatter) {
    for (Cell cell : row) {
      if (!formatter.formatCellValue(cell).isBlank()) {
        return false;
      }
    }
    return true;
  }

  private static BusinessException unreadable() {
    return error("file", "Không đọc được tệp Excel (.xlsx)");
  }

  private static BusinessException error(String field, String message) {
    return new BusinessException(
        CompanyErrorCode.CORPORATE_IMPORT_INVALID,
        "Tệp Excel không hợp lệ",
        List.of(new FieldViolation(field, message)));
  }
}
