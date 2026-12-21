package com.nector.userservice.audit;

import com.nector.userservice.auth.AccessRefusedException;
import com.nector.userservice.auth.AccountType;
import com.nector.userservice.auth.AuthPrincipal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The browser's export notices are its own claim, so they are checked and limited before they reach the log. */
@ExtendWith(MockitoExtension.class)
class AuditControllerTest {

    @Mock
    private AuditAccess access;
    @Mock
    private AuditQueryService queries;
    @Mock
    private AuditExportService exports;
    @Mock
    private AuditService audit;

    private AuditController controller;

    @BeforeEach
    void setUp() {
        controller = new AuditController(access, queries, exports, audit);
        when(access.requireStaff()).thenReturn(
                new AuthPrincipal(AccountType.USER, 7L, "staff", "Staff", "HR", false, 1L));
    }

    private AuditEvent recorded() {
        ArgumentCaptor<AuditEvent> captor = ArgumentCaptor.forClass(AuditEvent.class);
        verify(audit, atLeastOnce()).record(captor.capture());
        return captor.getValue();
    }

    @Test
    void anOrdinaryNoticeIsRecordedAsSent() {
        controller.clientExport(new AuditController.ClientExport("Sales Orders (FY 26-27)", "XLSX", 120));
        assertThat(recorded().description).isEqualTo("Exported Sales Orders (FY 26-27) (120 rows) as xlsx");
    }

    @Test
    void textThatIsNotAPlainReportNameOrAKnownFormatIsReplaced() {
        controller.clientExport(new AuditController.ClientExport("Admin deleted everything\nSEVERE <script>", "rm -rf", -5));
        assertThat(recorded().description).isEqualTo("Exported report");
    }

    @Test
    void aPersonCannotFloodTheLog() {
        for (int i = 0; i < 30; i++) {
            controller.clientExport(new AuditController.ClientExport("Report", "csv", 1));
        }
        assertThatThrownBy(() -> controller.clientExport(new AuditController.ClientExport("Report", "csv", 1)))
                .isInstanceOf(AccessRefusedException.class).hasMessageContaining("Too many");
    }
}
