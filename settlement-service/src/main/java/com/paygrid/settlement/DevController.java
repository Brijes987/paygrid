package com.paygrid.settlement;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Map;

/** Demo-only: stands in for the bank by writing the statement it would send. Off unless paygrid.settlement.dev-endpoints=true. */
@RestController
@RequestMapping("/api/v1/settlement/dev")
@ConditionalOnProperty(name = "paygrid.settlement.dev-endpoints", havingValue = "true")
public class DevController {

    private final SettlementService service;

    public DevController(SettlementService service) {
        this.service = service;
    }

    @PostMapping("/bank-statement")
    public Map<String, String> bankStatement(@RequestParam(required = false) LocalDate date,
                                             @RequestParam(defaultValue = "INR") String currency) {
        LocalDate day = date == null ? LocalDate.now(ZoneOffset.UTC) : date;
        return Map.of("statementFile", service.generateStatement(day, currency));
    }
}
