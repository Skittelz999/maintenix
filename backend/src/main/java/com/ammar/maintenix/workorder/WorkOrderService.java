package com.ammar.maintenix.workorder;

import com.ammar.maintenix.property.Property;
import com.ammar.maintenix.property.PropertyMemberRepository;
import com.ammar.maintenix.property.PropertyRepository;
import com.ammar.maintenix.user.User;
import com.ammar.maintenix.user.UserRepository;
import com.ammar.maintenix.user.UserRole;
import com.ammar.maintenix.workorder.dto.AssignTechnicianRequest;
import com.ammar.maintenix.workorder.dto.CreateWorkOrderRequest;
import com.ammar.maintenix.workorder.dto.UpdateWorkOrderStatusRequest;
import com.ammar.maintenix.workorder.dto.WorkOrderResponse;
import jakarta.persistence.EntityNotFoundException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Service
public class WorkOrderService {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(WorkOrderService.class);

    public record Creation(WorkOrderResponse order, boolean created) {}

    private final WorkOrderRepository workOrderRepository;
    private final PropertyRepository propertyRepository;
    private final UserRepository userRepository;
    private final PropertyMemberRepository propertyMemberRepository;

    public WorkOrderService(
            WorkOrderRepository workOrderRepository,
            PropertyRepository propertyRepository,
            UserRepository userRepository,
            PropertyMemberRepository propertyMemberRepository
    ) {
        this.workOrderRepository = workOrderRepository;
        this.propertyRepository = propertyRepository;
        this.userRepository = userRepository;
        this.propertyMemberRepository = propertyMemberRepository;
    }

    @Transactional
    @PreAuthorize("hasAnyRole('TENANT', 'ADMIN', 'AUTOMATION')")
    public Creation createWorkOrder(
            CreateWorkOrderRequest request,
            String currentUserEmail
    ) {

        String reference = request.getExternalReference();
        // Serialize referenced creates per account until commit, including the first insert.
        User user = reference == null ? getCurrentUser(currentUserEmail)
                : userRepository.findLockedByEmail(currentUserEmail).filter(User::isActive)
                        .orElseThrow(() -> new AccessDeniedException("Inactive or missing account"));
        if (reference == null ? user.getRole() == UserRole.AUTOMATION : reference.isBlank()) {
            throw new IllegalArgumentException("externalReference is required");
        }

        Property property = propertyRepository
                .findById(request.getPropertyId())
                .orElseThrow(() ->
                        new EntityNotFoundException("Property not found"));

        if (user.getRole() == UserRole.AUTOMATION && !property.isActive()) {
            throw new AccessDeniedException("Property is inactive");
        }

        if (user.getRole() == UserRole.TENANT
                && !propertyMemberRepository.existsByPropertyIdAndUserId(
                property.getId(),
                user.getId())) {

            throw new AccessDeniedException(
                    "Tenant is not a member of the property");
        }

        WorkOrderPriority priority = request.getPriority();

        if (priority == null) {
            priority = WorkOrderPriority.MEDIUM;
        }

        String fingerprint = null;
        if (reference != null) {
            fingerprint = fingerprint(request, priority);
            var existing = workOrderRepository.findByCreatedByIdAndExternalReference(user.getId(), reference);
            if (existing.isPresent()) {
                WorkOrder order = existing.get();
                if (!order.matchesCreation(fingerprint)) {
                    log.info("event=reference_conflict orderId={}", order.getId());
                    throw new WorkOrderConflictException("Reference already used with different creation data");
                }
                log.info("event=order_replay orderId={}", order.getId());
                return new Creation(mapToResponse(order), false);
            }
        }

        WorkOrder workOrder = new WorkOrder(
                property,
                user,
                request.getTitle(),
                request.getDescription()
        );

        workOrder.setPriority(priority);
        workOrder.recordCreation(reference, fingerprint);

        WorkOrder savedWorkOrder =
                workOrderRepository.save(workOrder);

        return new Creation(mapToResponse(savedWorkOrder), true);
    }

    private static String fingerprint(CreateWorkOrderRequest request, WorkOrderPriority priority) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (String field : List.of(request.getPropertyId().toString(), request.getTitle(),
                    request.getDescription(), priority.name())) {
                byte[] bytes = field.getBytes(StandardCharsets.UTF_8);
                digest.update(java.nio.ByteBuffer.allocate(4).putInt(bytes.length).array());
                digest.update(bytes);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    @Transactional(readOnly = true)
    public List<WorkOrderResponse> getVisibleWorkOrders(String currentUserEmail) {
        User currentUser = getCurrentUser(currentUserEmail);

        List<WorkOrder> workOrders = switch (currentUser.getRole()) {
            case AUTOMATION -> workOrderRepository.findByCreatedById(currentUser.getId());
            case ADMIN -> workOrderRepository.findAllWithDetails();
            case TENANT -> workOrderRepository.findAllVisibleToTenant(
                    currentUser.getId());
            case TECHNICIAN -> workOrderRepository.findByAssignedToId(
                    currentUser.getId());
        };

        List<WorkOrderResponse> responses =
                new ArrayList<>();

        for (WorkOrder workOrder : workOrders) {
            responses.add(mapToResponse(workOrder));
        }

        return responses;
    }

    @Transactional(readOnly = true)
    public WorkOrderResponse getVisibleWorkOrderById(
            UUID id,
            String currentUserEmail
    ) {

        WorkOrder workOrder = workOrderRepository
                .findById(id)
                .orElseThrow(() ->
                        new EntityNotFoundException(
                                "Work order not found with id: " + id));

        User currentUser = getCurrentUser(currentUserEmail);

        boolean hasAccess = switch (currentUser.getRole()) {
            case AUTOMATION -> workOrder.getCreatedBy().getId().equals(currentUser.getId());
            case ADMIN -> true;
            case TENANT -> propertyMemberRepository
                    .existsByPropertyIdAndUserId(
                            workOrder.getProperty().getId(),
                            currentUser.getId());
            case TECHNICIAN -> workOrder.getAssignedTo() != null
                    && workOrder.getAssignedTo().getId()
                    .equals(currentUser.getId());
        };

        if (!hasAccess) {
            throw new AccessDeniedException(
                    "You do not have access to this work order");
        }

        return mapToResponse(workOrder);
    }

    @Transactional
    @PreAuthorize("hasAnyRole('TECHNICIAN', 'ADMIN')")
    public WorkOrderResponse updateStatus(
            UUID id,
            UpdateWorkOrderStatusRequest request,
            String currentUserEmail) {

        WorkOrder workOrder = workOrderRepository
                .findById(id)
                .orElseThrow(() ->
                        new EntityNotFoundException(
                                "Work order not found with id: " + id));

        User currentUser = getCurrentUser(currentUserEmail);

        if (request.getStatus() == WorkOrderStatus.CLOSED
                && currentUser.getRole() != UserRole.ADMIN) {
            throw new AccessDeniedException("Only admins can close work orders");
        }

        if (currentUser.getRole() == UserRole.TECHNICIAN
                && (workOrder.getAssignedTo() == null
                || !workOrder.getAssignedTo().getId()
                .equals(currentUser.getId()))) {
            throw new AccessDeniedException(
                    "Technician is not assigned to this work order");
        }

        workOrder.transitionTo(request.getStatus());

        WorkOrder savedWorkOrder =
                workOrderRepository.save(workOrder);

        return mapToResponse(savedWorkOrder);
    }

    @Transactional
    @PreAuthorize("hasAnyRole('ADMIN', 'AUTOMATION')")
    public WorkOrderResponse assignTechnician(
            UUID workOrderId,
            AssignTechnicianRequest request, String currentUserEmail) {

        WorkOrder workOrder = workOrderRepository
                .findById(workOrderId)
                .orElseThrow(() ->
                        new EntityNotFoundException(
                                "Work order not found with id: "
                                        + workOrderId));

        User caller = getCurrentUser(currentUserEmail);
        if (caller.getRole() == UserRole.AUTOMATION) {
            if (!workOrder.getCreatedBy().getId().equals(caller.getId())) {
                throw new AccessDeniedException("Cannot assign another user's order");
            }
            if (workOrder.getStatus() != WorkOrderStatus.NEW || workOrder.getAssignedTo() != null) {
                throw new WorkOrderConflictException("Order is no longer new and unassigned");
            }
        }

        User user = userRepository
                .findById(request.getTechnicianId())
                .orElseThrow(() ->
                        new EntityNotFoundException(
                                "User not found with id: "
                                        + request.getTechnicianId()));

        if (user.getRole() != UserRole.TECHNICIAN) {
            throw new IllegalArgumentException(
                    "User is not a technician");
        }
        if (!user.isActive()) {
            throw new IllegalArgumentException("Technician account is inactive");
        }
        if (workOrder.getStatus() == WorkOrderStatus.COMPLETED
                || workOrder.getStatus() == WorkOrderStatus.CLOSED
                || workOrder.getStatus() == WorkOrderStatus.CANCELLED) {
            throw new IllegalArgumentException("Cannot assign a finished work order");
        }

        if (workOrder.getStatus() == WorkOrderStatus.NEW) {
            workOrder.transitionTo(WorkOrderStatus.ASSIGNED);
        }
        workOrder.setAssignedTo(user);

        WorkOrder savedWorkOrder =
                workOrderRepository.save(workOrder);

        return mapToResponse(savedWorkOrder);
    }

    private WorkOrderResponse mapToResponse(WorkOrder workOrder) {

        return new WorkOrderResponse(
                workOrder.getId(),
                workOrder.getProperty().getId(),
                workOrder.getProperty().getName(),
                workOrder.getCreatedBy().getId(),
                workOrder.getCreatedBy().getFirstName()
                        + " "
                        + workOrder.getCreatedBy().getLastName(),
                workOrder.getAssignedTo() == null
                        ? null
                        : workOrder.getAssignedTo().getId(),
                workOrder.getTitle(),
                workOrder.getDescription(),
                workOrder.getStatus(),
                workOrder.getPriority(),
                workOrder.getCreatedAt(),
                workOrder.getExternalReference(),
                workOrder.getUpdatedAt()
        );
    }

    private User getCurrentUser(String email) {
        User user = userRepository.findByEmail(email)
                .orElseThrow(() ->
                        new AccessDeniedException("Authenticated user not found"));

        if (!user.isActive()) {
            throw new AccessDeniedException("User account is inactive");
        }

        return user;
    }
}
