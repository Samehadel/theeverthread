package com.theeverthread.foundation.internal.service;

import com.theeverthread.foundation.api.dto.StatusView;
import com.theeverthread.foundation.api.service.StatusService;
import com.theeverthread.foundation.internal.repository.DatabaseStatusRepository;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
class StatusServiceImpl implements StatusService {
    private final DatabaseStatusRepository database;

    @Override
    public StatusView status() {
        database.checkConnection();
        return new StatusView("UP");
    }
}
