package com.se100.clinic.company;

import com.se100.clinic.company.CompanyDtos.EmployeeRow;
import com.se100.clinic.company.CompanyDtos.ImportRequest;
import com.se100.clinic.patient.PatientDtos.PatientCreateRequest;
import com.se100.clinic.patient.enums.Gender;
import com.se100.clinic.patient.enums.IdentityType;
import com.se100.clinic.shared.error.BusinessException;
import com.se100.clinic.shared.error.FieldViolation;
import jakarta.validation.Validator;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

/** Bounded RFC-4180 style CSV reader. Values never appear in validation errors. */
@Component
class CompanyCsv {
  static final int MAX_BYTES = 2 * 1024 * 1024;
  static final List<String> HEADER =
      List.of(
          "employeeCode",
          "fullName",
          "dateOfBirth",
          "gender",
          "phone",
          "contactEmail",
          "address",
          "identityType",
          "identityNumber",
          "identityIssuer");
  private final Validator validator;

  CompanyCsv(Validator validator) {
    this.validator = validator;
  }

  String template() {
    return "\uFEFF" + String.join(",", HEADER) + "\r\n";
  }

  ImportRequest read(MultipartFile file) {
    if (file.isEmpty() || file.getSize() > MAX_BYTES) {
      throw error("file", "CSV phải có dữ liệu và không quá 2 MiB");
    }
    String text;
    try (var stream = file.getInputStream()) {
      byte[] bytes = stream.readNBytes(MAX_BYTES + 1);
      if (bytes.length > MAX_BYTES) {
        throw error("file", "CSV không được quá 2 MiB");
      }
      text =
          StandardCharsets.UTF_8
              .newDecoder()
              .onMalformedInput(CodingErrorAction.REPORT)
              .onUnmappableCharacter(CodingErrorAction.REPORT)
              .decode(ByteBuffer.wrap(bytes))
              .toString();
    } catch (IOException e) {
      throw error("file", "Không đọc được CSV UTF-8");
    }
    if (text.startsWith("\uFEFF")) {
      text = text.substring(1);
    }
    return toRequest(parse(text));
  }

  /** Turns the header and rows of an employee list, from CSV or Excel, into a validated request. */
  ImportRequest toRequest(List<List<String>> records) {
    if (records.isEmpty() || !records.getFirst().equals(HEADER)) {
      throw error("file", "Dòng tiêu đề phải đúng mẫu tải về");
    }
    if (records.size() < 2) {
      throw error("file", "Tệp chưa có nhân viên");
    }
    List<EmployeeRow> employees = new ArrayList<>();
    List<FieldViolation> errors = new ArrayList<>();
    for (int i = 1; i < records.size(); i++) {
      List<String> row = records.get(i);
      String prefix = "employees[" + (i - 1) + "]";
      if (row.size() != HEADER.size()) {
        errors.add(new FieldViolation(prefix, "Dòng phải có đủ 10 cột"));
        continue;
      }
      LocalDate birth =
          convert(row.get(2), LocalDate::parse, prefix + ".patient.dateOfBirth", errors);
      Gender gender = convert(row.get(3), Gender::valueOf, prefix + ".patient.gender", errors);
      IdentityType identity =
          convert(row.get(7), IdentityType::valueOf, prefix + ".patient.identityType", errors);
      EmployeeRow employee =
          new EmployeeRow(
              row.get(0),
              new PatientCreateRequest(
                  row.get(1),
                  birth,
                  gender,
                  row.get(4),
                  row.get(5).isBlank() ? null : row.get(5),
                  row.get(6),
                  identity,
                  row.get(8),
                  row.get(9)));
      validator
          .validate(employee)
          .forEach(
              v ->
                  errors.add(
                      new FieldViolation(prefix + "." + v.getPropertyPath(), v.getMessage())));
      employees.add(employee);
    }
    if (!errors.isEmpty()) {
      throw new BusinessException(
          CompanyErrorCode.CORPORATE_IMPORT_INVALID,
          "Tệp có dòng không hợp lệ; chưa ghi dữ liệu",
          errors);
    }
    return new ImportRequest(employees);
  }

  private static <T> T convert(
      String value,
      java.util.function.Function<String, T> parser,
      String field,
      List<FieldViolation> errors) {
    try {
      return parser.apply(value.trim());
    } catch (RuntimeException e) {
      errors.add(new FieldViolation(field, "Sai định dạng"));
      return null;
    }
  }

  static List<List<String>> parse(String text) {
    List<List<String>> records = new ArrayList<>();
    List<String> record = new ArrayList<>();
    StringBuilder cell = new StringBuilder();
    boolean quoted = false, closed = false;
    for (int i = 0; i < text.length(); i++) {
      char c = text.charAt(i);
      if (c == '\u0000') {
        throw error("file", "CSV chứa ký tự không hợp lệ");
      }
      if (quoted) {
        if (c == '"') {
          if (i + 1 < text.length() && text.charAt(i + 1) == '"') {
            cell.append('"');
            i++;
          } else {
            quoted = false;
            closed = true;
          }
        } else {
          cell.append(c);
        }
        continue;
      }
      if (c == '"') {
        if (cell.length() > 0 || closed) {
          throw error("file", "Dấu nháy CSV không hợp lệ");
        }
        quoted = true;
      } else if (c == ',' || c == '\n' || c == '\r') {
        record.add(cell.toString());
        cell.setLength(0);
        closed = false;
        if (record.size() > HEADER.size()) {
          throw error("file", "CSV có quá nhiều cột");
        }
        if (c != ',') {
          records.add(List.copyOf(record));
          record.clear();
          if (records.size() > 501) {
            throw error("file", "Mỗi file tối đa 500 nhân viên");
          }
          if (c == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') {
            i++;
          }
        }
      } else {
        if (closed) {
          throw error("file", "Có ký tự sau dấu nháy đóng");
        }
        cell.append(c);
      }
    }
    if (quoted) {
      throw error("file", "CSV chưa đóng dấu nháy");
    }
    if (cell.length() > 0 || !record.isEmpty() || closed) {
      record.add(cell.toString());
      records.add(List.copyOf(record));
    }
    if (records.size() > 501) {
      throw error("file", "Mỗi file tối đa 500 nhân viên");
    }
    return records;
  }

  private static BusinessException error(String field, String message) {
    return new BusinessException(
        CompanyErrorCode.CORPORATE_IMPORT_INVALID,
        "CSV không hợp lệ",
        List.of(new FieldViolation(field, message)));
  }
}
