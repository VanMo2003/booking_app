package com.vanmo.booking_app_be.mapper;

import org.mapstruct.*;

import com.vanmo.booking_app_be.dto.request.AccountCreateRequest;
import com.vanmo.booking_app_be.dto.request.AccountUpdateRequest;
import com.vanmo.booking_app_be.dto.response.AccountResponse;
import com.vanmo.booking_app_be.entity.Account;

@Mapper(componentModel = "spring")
public interface AccountMapper {
    @Mapping(target = "onCreate", ignore = true)
    @Mapping(target = "onUpdate", ignore = true)
    @Mapping(target = "status", constant = "true")
    @Mapping(target = "locked", constant = "false")
    Account toEntity(AccountCreateRequest req);

    @BeanMapping(nullValuePropertyMappingStrategy = NullValuePropertyMappingStrategy.IGNORE)
    @Mapping(target = "onCreate", ignore = true)
    @Mapping(target = "onUpdate", ignore = true)
    // Never copied as is: AccountServiceImpl.update hashes it. Mapping it here stored a changed password in
    // plaintext - readable in the table, and the account could no longer log in (bcrypt never matches plaintext).
    @Mapping(target = "password", ignore = true)
    // The lock is applied by AccountServiceImpl.update (status = !locked); the legacy column is never written here.
    @Mapping(target = "status", ignore = true)
    void updateEntity(@MappingTarget Account entity, AccountUpdateRequest req);

    @Mapping(target = "status", expression = "java(!entity.isLockedOut())")
    AccountResponse toResponse(Account entity);
}
