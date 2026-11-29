package com.nector.userservice.interceptors.reports.service;

import com.nector.userservice.interceptors.reports.dto.DeliveryConfirmationRowDto;
import com.nector.userservice.interceptors.reports.dto.DispatchRegisterRowDto;
import com.nector.userservice.interceptors.reports.dto.DistributorDocumentDto;
import com.nector.userservice.interceptors.reports.dto.PendingDispatchRowDto;
import com.nector.userservice.interceptors.reports.dto.ReportFilterRequest;
import org.springframework.data.domain.Page;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

public interface DispatchReportService {
    Page<DispatchRegisterRowDto> getRegister(ReportFilterRequest filter);
    Map<String, Object> getSummary(ReportFilterRequest filter);
    Page<PendingDispatchRowDto> getPendingDispatches(ReportFilterRequest filter);
    Page<DeliveryConfirmationRowDto> getDeliveryConfirmations(ReportFilterRequest filter);
    List<DistributorDocumentDto> getDistributorDocuments(DistributorDocumentDto.Type type, Long distributorId,
                                                         LocalDate startDate, LocalDate endDate);
}
