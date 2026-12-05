package com.se100.clinic.company;

import static org.assertj.core.api.Assertions.*;

import com.se100.clinic.shared.error.BusinessException;
import jakarta.validation.Validation;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.*;
import org.springframework.mock.web.MockMultipartFile;

class CompanyCsvTest {
  private static jakarta.validation.ValidatorFactory factory;
  private CompanyCsv csv;

  @BeforeAll
  static void setupFactory() {
    factory = Validation.buildDefaultValidatorFactory();
  }

  @AfterAll
  static void closeFactory() {
    factory.close();
  }

  @BeforeEach
  void setup() {
    csv = new CompanyCsv(factory.getValidator());
  }

  @Test
  void acceptsBomCrLfQuotedCommasAndEscapedQuotes() {
    var request =
        csv.read(
            file(
                csv.template()
                    + "EMP1,\"Nguyen \"\"Van\"\" A\",1990-01-02,MALE,0901234567,a@example.test,\"12, ABC\",CCCD,079123456789,VN\r\n"));
    assertThat(request.employees()).hasSize(1);
    assertThat(request.employees().getFirst().patient().fullName()).isEqualTo("Nguyen \"Van\" A");
    assertThat(request.employees().getFirst().patient().address()).isEqualTo("12, ABC");
  }

  @Test
  void reportsAllBadRowsWithoutEchoingSensitiveValues() {
    String data =
        csv.template()
            + "EMP1,A,not-a-date,INVALID,invalid-phone,private-invalid-email,addr,CCCD,private-id,VN\n"
            + "EMP2,B,wrong,MALE,0901234567,,addr,INVALID,secret-id,VN\n";
    assertThatThrownBy(() -> csv.read(file(data)))
        .isInstanceOfSatisfying(
            BusinessException.class,
            e -> {
              assertThat(e.getErrorCode()).isEqualTo(CompanyErrorCode.CORPORATE_IMPORT_INVALID);
              assertThat(e.getViolations())
                  .anyMatch(v -> v.field().startsWith("employees[0]"))
                  .anyMatch(v -> v.field().startsWith("employees[1]"));
              assertThat(e.getViolations().toString())
                  .doesNotContain("private", "secret-id", "not-a-date");
            });
  }

  @Test
  void rejectsHeaderOnlyWrongHeaderInvalidUtf8AndOversizedFiles() {
    for (String text : new String[] {"", csv.template(), "unexpected\nvalue\n"}) {
      assertThatThrownBy(() -> csv.read(file(text))).isInstanceOf(BusinessException.class);
    }
    assertThatThrownBy(
            () -> csv.read(new MockMultipartFile("file", new byte[] {(byte) 0xC3, 0x28})))
        .isInstanceOf(BusinessException.class);
    assertThatThrownBy(
            () -> csv.read(new MockMultipartFile("file", new byte[CompanyCsv.MAX_BYTES + 1])))
        .isInstanceOf(BusinessException.class);
  }

  @Test
  void rejectsBrokenQuotesExtraColumnsAndTooManyRecords() {
    for (String text :
        new String[] {"a\"b", "\"abc", "\"a\"suffix", ",".repeat(11), "a\n".repeat(502)}) {
      assertThatThrownBy(() -> CompanyCsv.parse(text)).isInstanceOf(BusinessException.class);
    }
    assertThat(CompanyCsv.parse("a,\"b\nc\"\r\n")).containsExactly(java.util.List.of("a", "b\nc"));
  }

  private MockMultipartFile file(String text) {
    return new MockMultipartFile(
        "file", "employees.csv", "text/csv", text.getBytes(StandardCharsets.UTF_8));
  }
}
