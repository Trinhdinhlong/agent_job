package com.copilot.vlance.repository;

import com.copilot.vlance.domain.ConfigVersionEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ConfigVersionRepository extends JpaRepository<ConfigVersionEntity, Long> {

    List<ConfigVersionEntity> findAllByOrderByVersionNumberDesc();

    List<ConfigVersionEntity> findByTenantIdOrderByVersionNumberDesc(Long tenantId);

    Optional<ConfigVersionEntity> findByIdAndConfigKey(Long id, String configKey);

    Optional<ConfigVersionEntity> findByIdAndTenantIdAndConfigKey(Long id, Long tenantId, String configKey);

    Optional<ConfigVersionEntity> findFirstByConfigKeyAndStatus(String configKey, String status);

    Optional<ConfigVersionEntity> findFirstByTenantIdAndConfigKeyAndStatus(Long tenantId, String configKey, String status);

    Optional<ConfigVersionEntity> findTopByConfigKeyOrderByVersionNumberDesc(String configKey);

    Optional<ConfigVersionEntity> findTopByTenantIdAndConfigKeyOrderByVersionNumberDesc(Long tenantId, String configKey);
}
