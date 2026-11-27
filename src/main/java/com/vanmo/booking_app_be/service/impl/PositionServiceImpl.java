package com.vanmo.booking_app_be.service.impl;

import java.util.List;

import org.springframework.stereotype.Service;

import com.vanmo.booking_app_be.dto.request.PositionCreateRequest;
import com.vanmo.booking_app_be.dto.request.PositionUpdateRequest;
import com.vanmo.booking_app_be.dto.response.PositionResponse;
import com.vanmo.booking_app_be.entity.Position;
import com.vanmo.booking_app_be.exception.ResourceNotFoundException;
import com.vanmo.booking_app_be.mapper.PositionMapper;
import com.vanmo.booking_app_be.repository.PositionRepository;
import com.vanmo.booking_app_be.security.AccessGuard;
import com.vanmo.booking_app_be.service.PositionService;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class PositionServiceImpl implements PositionService {
    // The catalog is shared by every hotel and "managed by admins" - but nothing checked it, so any signed-in
    // account, a guest included, could create, rename or delete a room type or a position for everyone.
    private final AccessGuard accessGuard;

    private final PositionRepository positionRepository;
    private final PositionMapper positionMapper;
    private final com.vanmo.booking_app_be.repository.EmployeeRepository employeeRepository;

    @Override
    public PositionResponse create(PositionCreateRequest req) {
        accessGuard.requireAdmin();
        Position entity = positionMapper.toEntity(req);
        positionRepository.save(entity);
        PositionResponse positionResponse = positionMapper.toResponse(entity);
        return positionResponse;
    }

    @Override
    public PositionResponse update(Long id, PositionUpdateRequest req) {
        accessGuard.requireAdmin();
        Position entity = positionRepository
                .findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Position not found id=" + id));
        positionMapper.updateEntity(entity, req);
        return positionMapper.toResponse(positionRepository.save(entity));
    }

    @Override
    public PositionResponse getById(Long id) {
        Position entity = positionRepository
                .findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Position not found id=" + id));
        return positionMapper.toResponse(entity);
    }

    @Override
    public List<PositionResponse> getAll() {
        List<PositionResponse> positionResponses = positionRepository.findAll().stream()
                .map(positionMapper::toResponse)
                .toList();
        return positionResponses;
    }

    @Override
    public void delete(Long id) {
        accessGuard.requireAdmin();
        Position entity = positionRepository
                .findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Position not found id=" + id));
        // Shared by every hotel: a position some employee still holds reached the foreign key (409 "duplicate data").
        checkUnused(employeeRepository.existsByPosition_Id(id));
        positionRepository.delete(entity);
    }

    static void checkUnused(boolean heldByEmployees) {
        if (heldByEmployees) {
            throw new IllegalStateException(
                    "Chức vụ này đang được gán cho nhân viên - đổi chức vụ của họ trước khi xoá.");
        }
    }
}
