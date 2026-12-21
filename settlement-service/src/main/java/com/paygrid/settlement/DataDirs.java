package com.paygrid.settlement;

import org.springframework.stereotype.Component;

import java.nio.file.Path;

/** Where files live: payout files the bank receives, and statements the bank sends back. */
@Component
public class DataDirs {

    private final Path root;

    public DataDirs(SettlementProperties props) {
        this.root = Path.of(props.dataDir()).toAbsolutePath().normalize();
    }

    public Path payouts() { return root.resolve("payouts"); }
    public Path statements() { return root.resolve("statements"); }
}
