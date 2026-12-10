package com.helium.core.wallet.application;

import com.helium.core.authuser.application.TrustedSystemActorAuthentication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(prefix = "helium.wallet.sweep", name = "enabled", havingValue = "true")
public class DepositSweepWorker {
    private final DepositSweepService sweepService;

    public DepositSweepWorker(DepositSweepService sweepService) {
        this.sweepService = sweepService;
    }

    @Scheduled(fixedDelayString = "${helium.wallet.sweep.poll-interval-ms:60000}")
    public void sweep() {
        Authentication previous = SecurityContextHolder.getContext().getAuthentication();
        SecurityContextHolder.getContext().setAuthentication(TrustedSystemActorAuthentication.chainMonitor());
        try {
            sweepService.sweepEligibleDeposits();
        } finally {
            if (previous == null) {
                SecurityContextHolder.clearContext();
            } else {
                SecurityContextHolder.getContext().setAuthentication(previous);
            }
        }
    }
}
