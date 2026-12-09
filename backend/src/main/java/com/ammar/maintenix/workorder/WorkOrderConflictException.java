package com.ammar.maintenix.workorder;

public class WorkOrderConflictException extends RuntimeException {
    public WorkOrderConflictException(String message) {
        super(message);
    }
}
