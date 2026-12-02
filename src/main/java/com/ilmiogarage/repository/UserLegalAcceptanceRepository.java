package com.ilmiogarage.repository;

import com.ilmiogarage.model.entity.UserLegalAcceptance;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public interface UserLegalAcceptanceRepository extends JpaRepository<UserLegalAcceptance, UUID> {
    List<UserLegalAcceptance> findAllByUserIdOrderByAcceptedAtDesc(UUID userId);
}
