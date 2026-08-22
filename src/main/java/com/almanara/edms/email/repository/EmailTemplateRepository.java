package com.almanara.edms.email.repository;

import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.email.entity.EmailTemplate;

import java.util.Optional;
import java.util.UUID;

public interface EmailTemplateRepository extends BaseRepository<EmailTemplate, UUID> {
    Optional<EmailTemplate> findByName(String name);
}