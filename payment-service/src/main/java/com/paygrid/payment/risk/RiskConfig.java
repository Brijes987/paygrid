package com.paygrid.payment.risk;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;

@Configuration
@EnableConfigurationProperties(RiskProperties.class)
public class RiskConfig {

    @Bean
    RiskEngine riskEngine(RiskProperties props) {
        return new RiskEngine(List.of(
                new HighAmountRule(props),
                new VelocityRule(props),
                new AmountSpikeRule(props)), props);
    }
}
