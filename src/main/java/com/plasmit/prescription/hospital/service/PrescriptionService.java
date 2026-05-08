package com.plasmit.prescription.hospital.service;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import com.plasmit.prescription.hospital.exception.ApiException;
import com.plasmit.prescription.hospital.repository.PrescriptionRepository;
import com.plasmit.prescription.hospital.repository.PrescriptionRepository.AdviceRecord;
import com.plasmit.prescription.hospital.repository.PrescriptionRepository.DiagnosisRecord;
import com.plasmit.prescription.hospital.repository.PrescriptionRepository.MedicineRecord;
import com.plasmit.prescription.hospital.repository.PrescriptionRepository.PrescriptionRecord;
import com.plasmit.prescription.hospital.security.SecurityConfig.CurrentUser;
import com.plasmit.prescription.hospital.security.SecurityConfig.TenantContext;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PrescriptionService {

    private static final Logger log = LoggerFactory.getLogger(PrescriptionService.class);

    private final PrescriptionRepository repository;

    public PrescriptionService(PrescriptionRepository repository) {
        this.repository = repository;
    }

    public List<PrescriptionRecord> listPrescriptions(
            Long patientId,
            Long doctorId,
            Long appointmentId,
            String status,
            Integer page,
            Integer size
    ) {
        CurrentUser currentUser = requireUser();
        requirePermission(currentUser, "prescriptions.view");

        int safePage = page == null || page < 1 ? 1 : page;
        int safeSize = size == null || size < 1 ? 20 : Math.min(size, 100);
        int offset = (safePage - 1) * safeSize;

        log.info("List prescriptions request. tenantId={} hospitalId={} branchId={} patientId={} doctorId={} appointmentId={}",
                currentUser.getTenantId(),
                currentUser.getHospitalId(),
                currentUser.getBranchId(),
                patientId,
                doctorId,
                appointmentId);

        return repository.findPrescriptions(
                currentUser.getTenantId(),
                currentUser.getHospitalId(),
                currentUser.getBranchId(),
                patientId,
                doctorId,
                appointmentId,
                status,
                safeSize,
                offset
        );
    }

    public PrescriptionDetailResponse getPrescription(Long prescriptionId) {
        CurrentUser currentUser = requireUser();
        requirePermission(currentUser, "prescriptions.view");

        PrescriptionRecord prescription = repository.findById(
                prescriptionId,
                currentUser.getTenantId(),
                currentUser.getHospitalId(),
                currentUser.getBranchId()
        ).orElseThrow(() -> ApiException.notFound("Prescription not found."));

        return buildDetail(currentUser, prescription);
    }

    @Transactional
    public PrescriptionDetailResponse createPrescription(CreatePrescriptionRequest request) {
        CurrentUser currentUser = requireUser();
        requirePermission(currentUser, "prescriptions.create");

        log.info("Create prescription request. tenantId={} hospitalId={} patientId={} doctorId={} appointmentId={}",
                currentUser.getTenantId(),
                currentUser.getHospitalId(),
                request.patientId(),
                request.doctorId(),
                request.appointmentId());

        validateRelations(
                currentUser,
                request.patientId(),
                request.doctorId(),
                request.appointmentId()
        );

        String prescriptionNumber = repository.generateNextPrescriptionNumber(currentUser.getHospitalId());

        Long prescriptionId = repository.createPrescription(
                currentUser.getTenantId(),
                currentUser.getHospitalId(),
                currentUser.getBranchId(),
                currentUser.getDepartmentId(),
                currentUser.getUserId(),
                prescriptionNumber,
                request
        );

        repository.replaceMedicines(
                prescriptionId,
                currentUser.getTenantId(),
                currentUser.getHospitalId(),
                currentUser.getBranchId(),
                request.medicines()
        );

        repository.replaceDiagnoses(
                prescriptionId,
                currentUser.getTenantId(),
                currentUser.getHospitalId(),
                currentUser.getBranchId(),
                request.diagnoses()
        );

        repository.replaceAdvice(
                prescriptionId,
                currentUser.getTenantId(),
                currentUser.getHospitalId(),
                currentUser.getBranchId(),
                request.adviceList()
        );

        log.info("Prescription created successfully. prescriptionId={} prescriptionNumber={}",
                prescriptionId,
                prescriptionNumber);

        return getPrescription(prescriptionId);
    }

    @Transactional
    public PrescriptionDetailResponse updatePrescription(Long prescriptionId, UpdatePrescriptionRequest request) {
        CurrentUser currentUser = requireUser();
        requirePermission(currentUser, "prescriptions.update");

        PrescriptionRecord existing = repository.findById(
                prescriptionId,
                currentUser.getTenantId(),
                currentUser.getHospitalId(),
                currentUser.getBranchId()
        ).orElseThrow(() -> ApiException.notFound("Prescription not found."));

        if (!"ACTIVE".equals(existing.status())) {
            throw ApiException.badRequest("Only ACTIVE prescription can be updated.");
        }

        int updated = repository.updatePrescription(
                prescriptionId,
                currentUser.getTenantId(),
                currentUser.getHospitalId(),
                currentUser.getBranchId(),
                currentUser.getUserId(),
                request
        );

        if (updated == 0) {
            throw ApiException.notFound("Prescription not found.");
        }

        repository.replaceMedicines(
                prescriptionId,
                currentUser.getTenantId(),
                currentUser.getHospitalId(),
                currentUser.getBranchId(),
                request.medicines()
        );

        repository.replaceDiagnoses(
                prescriptionId,
                currentUser.getTenantId(),
                currentUser.getHospitalId(),
                currentUser.getBranchId(),
                request.diagnoses()
        );

        repository.replaceAdvice(
                prescriptionId,
                currentUser.getTenantId(),
                currentUser.getHospitalId(),
                currentUser.getBranchId(),
                request.adviceList()
        );

        log.info("Prescription updated successfully. prescriptionId={} userId={}",
                prescriptionId,
                currentUser.getUserId());

        return getPrescription(prescriptionId);
    }

    @Transactional
    public Map<String, Object> cancelPrescription(Long prescriptionId) {
        CurrentUser currentUser = requireUser();
        requirePermission(currentUser, "prescriptions.cancel");

        int updated = repository.cancelPrescription(
                prescriptionId,
                currentUser.getTenantId(),
                currentUser.getHospitalId(),
                currentUser.getBranchId(),
                currentUser.getUserId()
        );

        if (updated == 0) {
            throw ApiException.notFound("Prescription not found or already cancelled.");
        }

        log.info("Prescription cancelled successfully. prescriptionId={} userId={}",
                prescriptionId,
                currentUser.getUserId());

        return Map.of("prescriptionId", prescriptionId, "cancelled", true);
    }

    public List<PrescriptionRecord> patientHistory(Long patientId) {
        return listPrescriptions(patientId, null, null, "ACTIVE", 1, 100);
    }

    public List<PrescriptionRecord> appointmentPrescriptions(Long appointmentId) {
        return listPrescriptions(null, null, appointmentId, null, 1, 20);
    }

    private PrescriptionDetailResponse buildDetail(CurrentUser currentUser, PrescriptionRecord prescription) {
        List<MedicineRecord> medicines = repository.findMedicines(
                prescription.id(),
                currentUser.getTenantId(),
                currentUser.getHospitalId()
        );

        List<DiagnosisRecord> diagnoses = repository.findDiagnoses(
                prescription.id(),
                currentUser.getTenantId(),
                currentUser.getHospitalId()
        );

        List<AdviceRecord> adviceList = repository.findAdvice(
                prescription.id(),
                currentUser.getTenantId(),
                currentUser.getHospitalId()
        );

        return new PrescriptionDetailResponse(
                prescription,
                medicines,
                diagnoses,
                adviceList
        );
    }

    private void validateRelations(CurrentUser currentUser, Long patientId, Long doctorId, Long appointmentId) {
        if (!repository.patientExists(currentUser.getTenantId(), currentUser.getHospitalId(), patientId)) {
            throw ApiException.notFound("Patient not found.");
        }

        if (!repository.doctorExists(currentUser.getTenantId(), currentUser.getHospitalId(), doctorId)) {
            throw ApiException.notFound("Doctor not found.");
        }

        if (!repository.appointmentExists(
                currentUser.getTenantId(),
                currentUser.getHospitalId(),
                patientId,
                doctorId,
                appointmentId
        )) {
            throw ApiException.notFound("Appointment not found for selected patient and doctor.");
        }

        log.info("Prescription relations validated. patientId={} doctorId={} appointmentId={}",
                patientId,
                doctorId,
                appointmentId);
    }

    private CurrentUser requireUser() {
        CurrentUser currentUser = TenantContext.get();

        if (currentUser == null) {
            throw ApiException.unauthorized("Authentication required.");
        }

        return currentUser;
    }

    private void requirePermission(CurrentUser currentUser, String permission) {
        if (!currentUser.hasPermission(permission)) {
            log.warn("Permission denied. userId={} permission={}",
                    currentUser.getUserId(),
                    permission);

            throw ApiException.forbidden("Permission denied.");
        }
    }

    public record CreatePrescriptionRequest(
            @NotNull(message = "Patient id is required.")
            Long patientId,

            @NotNull(message = "Doctor id is required.")
            Long doctorId,

            Long appointmentId,

            @NotBlank(message = "Chief complaint is required.")
            String chiefComplaint,

            String clinicalNotes,
            String diagnosisSummary,
            String adviceSummary,
            LocalDate followupDate,

            List<MedicineRequest> medicines,
            List<DiagnosisRequest> diagnoses,
            List<String> adviceList
    ) {
    }

    public record UpdatePrescriptionRequest(
            @NotBlank(message = "Chief complaint is required.")
            String chiefComplaint,

            String clinicalNotes,
            String diagnosisSummary,
            String adviceSummary,
            LocalDate followupDate,

            List<MedicineRequest> medicines,
            List<DiagnosisRequest> diagnoses,
            List<String> adviceList
    ) {
    }

    public record MedicineRequest(
            @NotBlank(message = "Medicine name is required.")
            @Size(max = 200, message = "Medicine name must be within 200 characters.")
            String medicineName,

            String dosage,
            String frequency,
            String duration,
            String route,
            String timing,
            String instructions
    ) {
    }

    public record DiagnosisRequest(
            @NotBlank(message = "Diagnosis name is required.")
            String diagnosisName,

            String diagnosisCode,
            String notes
    ) {
    }

    public record PrescriptionDetailResponse(
            PrescriptionRecord prescription,
            List<MedicineRecord> medicines,
            List<DiagnosisRecord> diagnoses,
            List<AdviceRecord> adviceList
    ) {
    }
}