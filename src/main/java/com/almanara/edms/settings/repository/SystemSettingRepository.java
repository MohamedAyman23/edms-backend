package com.almanara.edms.settings.repository;

import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.settings.entity.SystemSetting;

import java.util.Optional;
import java.util.UUID;

public interface SystemSettingRepository extends BaseRepository<SystemSetting, UUID> {

    Optional<SystemSetting> findByKey(String key);

    boolean existsByKey(String key);

    Optional<SystemSetting> findByKeyAndActiveTrue(String key);
}