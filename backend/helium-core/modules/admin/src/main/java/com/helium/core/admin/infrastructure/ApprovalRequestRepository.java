package com.helium.core.admin.infrastructure;

import java.util.List;
import com.helium.core.admin.domain.ApprovalRequest;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ApprovalRequestRepository extends JpaRepository<ApprovalRequest, UUID> {
    List<ApprovalRequest> findTop200ByStatusOrderByCreatedAtDesc(ApprovalRequest.Status status);

    List<ApprovalRequest> findTop200ByOrderByCreatedAtDesc();
}
