package com.almanara.edms.security.mapper;

import com.almanara.edms.common.dto.EntityMapper;
import com.almanara.edms.security.dto.RoleResponse;
import com.almanara.edms.security.dto.UserRequest;
import com.almanara.edms.security.dto.UserResponse;
import com.almanara.edms.security.entity.Role;
import com.almanara.edms.security.entity.User;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingTarget;
import org.mapstruct.Named;
import org.mapstruct.NullValuePropertyMappingStrategy;

import java.util.Set;
import java.util.stream.Collectors;

@Mapper(componentModel = "spring")
public interface UserMapper extends EntityMapper<User, UserResponse, UserRequest> {

    @Override
    @Mapping(target = "roles", source = "roles", qualifiedByName = "toRoleResponses")
    UserResponse toResponse(User entity);

    @Override
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "active", ignore = true)
    @Mapping(target = "passwordHash", ignore = true) // handled in service
    @Mapping(target = "roles", ignore = true)        // handled in service
    @Mapping(target = "enabled", ignore = true)
    @Mapping(target = "accountNonLocked", ignore = true)
    @Mapping(target = "userStatus", ignore = true)
    @Mapping(target = "tokensValidAfter", ignore = true)
    User toEntity(UserRequest request);

    @Override
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "createdBy", ignore = true)
    @Mapping(target = "updatedBy", ignore = true)
    @Mapping(target = "version", ignore = true)
    @Mapping(target = "active", ignore = true)
    @Mapping(target = "passwordHash", ignore = true) // handled in service
    @Mapping(target = "roles", ignore = true)        // handled in service
    @Mapping(target = "enabled", ignore = true)
    @Mapping(target = "accountNonLocked", ignore = true)
    @Mapping(target = "tokensValidAfter", ignore = true)
    // userStatus is optional in the request and NOT NULL on the entity: omitting it must keep the current value
    @Mapping(target = "userStatus", nullValuePropertyMappingStrategy = NullValuePropertyMappingStrategy.IGNORE)
    void updateEntityFromRequest(UserRequest request, @MappingTarget User entity);

    @Named("toRoleResponses")
    default Set<RoleResponse> toRoleResponses(Set<Role> roles) {
        if (roles == null)
            return Set.of();
        return roles.stream()
                .map(r -> new RoleResponse(
                        r.getId(),
                        r.getName(),
                        r.getDescription(),
                        null, // permissions intentionally omitted — they are not needed in the user response
                        r.isHrAssignable(),
                        r.getSystemKey(),
                        r.isActive(),
                        r.getCreatedAt(),
                        r.getUpdatedAt(),
                        r.getCreatedBy(),
                        r.getUpdatedBy()))
                .collect(Collectors.toSet());
    }
}