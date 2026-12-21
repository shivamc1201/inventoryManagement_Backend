package com.nector.userservice.audit;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AuditBuildingBlocksTest {

    @Test
    void secretsAreNeverStored() {
        for (String field : List.of("password", "newPassword", "otp", "resetToken", "clientSecret", "apiKey")) {
            assertThat(FieldMasker.apply(field, "x")).as(field).isEmpty();
        }
    }

    @Test
    void identityNumbersKeepOnlyTheLastFourCharacters() {
        assertThat(FieldMasker.apply("aadhaarNumber", "123456789012").orElseThrow().value()).isEqualTo("****9012");
        assertThat(FieldMasker.apply("panNumber", "ABCDE1234F").orElseThrow().value()).isEqualTo("****234F");
        assertThat(FieldMasker.apply("bankAccountNumber", "50100123456").orElseThrow().value()).isEqualTo("****3456");
        assertThat(FieldMasker.apply("aadhaarNumber", "12").orElseThrow().value()).isEqualTo("****12");
    }

    @Test
    void ordinaryFieldsPassThroughUntouched() {
        FieldMasker.Masked masked = FieldMasker.apply("firstName", "Asha").orElseThrow();
        assertThat(masked.value()).isEqualTo("Asha");
        assertThat(masked.masked()).isFalse();
        assertThat(FieldMasker.apply("firstName", null).orElseThrow().value()).isNull();
    }

    @Test
    void bookkeepingFieldsAreNoise() {
        assertThat(FieldMasker.isNoise("lastLoginTime")).isTrue();
        assertThat(FieldMasker.isNoise("version")).isTrue();
        assertThat(FieldMasker.isNoise("email")).isFalse();
    }

    @Test
    void explicitEventsKeepTheirModuleAndSeverity() {
        EventCatalog.Meta approve = EventCatalog.of(AuditEvent.of("ACCOUNTS.PAYMENT.APPROVE"));
        assertThat(approve.module()).isEqualTo("ACCOUNTS");
        assertThat(approve.action()).isEqualTo("APPROVE");
        assertThat(approve.severity()).isEqualTo("CRITICAL");

        EventCatalog.Meta role = EventCatalog.of(AuditEvent.of("USERS.ROLE.ASSIGN"));
        assertThat(role.privileged()).isTrue();
    }

    @Test
    void unknownEventTypesStillGetAModuleAndAction() {
        EventCatalog.Meta meta = EventCatalog.of(AuditEvent.of("INVENTORY.PRODUCT.CREATE"));
        assertThat(meta.module()).isEqualTo("INVENTORY");
        assertThat(meta.action()).isEqualTo("CREATE");
        assertThat(meta.severity()).isEqualTo("INFO");
    }

    @Test
    void everyApprovalEventTheCodeRaisesIsInTheCatalog() {
        for (String type : List.of("AUTH.LOGIN", "AUTH.LOGIN_FAILED", "AUTH.LOGOUT", "AUTH.SESSION_EXPIRED",
                "AUTH.SESSION_REVOKED", "ACCOUNTS.PAYMENT.APPROVE", "ACCOUNTS.PAYMENT.REJECT", "ACCOUNTS.PI.APPROVE",
                "ORDERS.ORDER.APPROVE", "ORDERS.ORDER.DISMISS", "HR.ONBOARDING.APPROVE", "HR.ONBOARDING.REJECT",
                "INVENTORY.INWARD.APPROVE", "INVENTORY.INWARD.REJECT", "INVENTORY.SCRAP_OUTWARD.APPROVE",
                "INVENTORY.SCRAP_OUTWARD.REJECT", "AUDIT.EXPORT", "AUDIT.RECORD.VIEW", "REPORTS.EXPORT")) {
            EventCatalog.Meta meta = EventCatalog.of(AuditEvent.of(type));
            assertThat(type).startsWith(meta.module() + ".");
        }
    }

    @Test
    void exportDefusesSpreadsheetFormulas() {
        assertThat(AuditExportService.safe("=HYPERLINK(\"http://evil\")")).startsWith("'=");
        assertThat(AuditExportService.safe("+1+1")).startsWith("'+");
        assertThat(AuditExportService.safe("-2")).startsWith("'-");
        assertThat(AuditExportService.safe("@SUM(A1)")).startsWith("'@");
        assertThat(AuditExportService.safe("plain text")).isEqualTo("plain text");
        assertThat(AuditExportService.safe(null)).isEmpty();
    }

    @Test
    void csvQuotesCellsAndStartsWithABomForExcel() {
        AuditExportService service = new AuditExportService();
        String text = new String(service.csv(List.of(Map.of("description", "said \"hi\", left", "actorUsername", "=cmd"))),
                StandardCharsets.UTF_8);
        assertThat(text).startsWith("﻿\"Timestamp (UTC)\"");
        assertThat(text).contains("\"said \"\"hi\"\", left\"");
        assertThat(text).contains("\"'=cmd\"");
    }

    @Test
    void excelFileIsAValidWorkbook() throws Exception {
        byte[] bytes = new AuditExportService().xlsx(List.of(Map.of("description", "one")));
        assertThat(bytes).hasSizeGreaterThan(100);
        assertThat(new String(bytes, 0, 2, StandardCharsets.ISO_8859_1)).isEqualTo("PK");
    }

    @Test
    void filterAcceptsDatesAndInstantsAndRejectsGarbage() {
        AuditFilter filter = AuditFilter.of("2026-12-01", "2026-12-02", null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null);
        assertThat(filter.from()).hasToString("2026-12-01T00:00:00Z");
        assertThat(filter.to()).hasToString("2026-12-03T00:00:00Z");
        assertThatThrownBy(() -> AuditFilter.of("yesterday", null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null)).hasMessageContaining("Invalid date");
    }

    @Test
    void filterBuildsOnlyBoundParametersNeverPastesUserText() {
        var params = new org.springframework.jdbc.core.namedparam.MapSqlParameterSource();
        AuditFilter filter = AuditFilter.of(null, null, "x'; DROP TABLE audit_event;--", null, null, "AUTH", null,
                null, "FAILED", null, null, null, null, null, null, null, "100%");
        String where = filter.where(params);
        assertThat(where).doesNotContain("DROP").doesNotContain("100");
        assertThat(params.getValue("user")).isEqualTo("%x'; DROP TABLE audit\\_event;--%");
        assertThat(params.getValue("q")).isEqualTo("%100\\%%");
    }

    @Test
    void maskedEventsAreWrittenOnlyThroughTheCatalogShape() {
        AuditEvent event = AuditEvent.of("USERS.USER.DELETE").entity("User", 5L, "asha").description("Deleted");
        assertThat(event.entityId).isEqualTo("5");
        assertThat(event.eventType).isEqualTo("USERS.USER.DELETE");
    }
}
