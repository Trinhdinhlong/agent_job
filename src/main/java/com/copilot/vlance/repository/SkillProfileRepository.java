package com.copilot.vlance.repository;

import com.copilot.vlance.domain.SkillProfileEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface SkillProfileRepository extends JpaRepository<SkillProfileEntity, Long> {
    Optional<SkillProfileEntity> findByTenantId(Long tenantId);
}
