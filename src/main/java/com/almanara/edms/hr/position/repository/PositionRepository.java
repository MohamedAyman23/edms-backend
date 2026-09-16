package com.almanara.edms.hr.position.repository;

import java.util.Optional;
import java.util.UUID;

import com.almanara.edms.common.repository.BaseRepository;
import com.almanara.edms.hr.position.entity.Position;

public interface PositionRepository extends BaseRepository<Position, UUID> {

    Optional<Position> findByCode(String code);

    boolean existsByCode(String code);
}