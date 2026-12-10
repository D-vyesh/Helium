package com.helium.core.wallet.application;

import com.helium.core.authuser.application.SecurityContextData;
import com.helium.core.authuser.application.TotpPort;
import com.helium.core.wallet.domain.Asset;
import com.helium.core.wallet.domain.BlockchainNetwork;
import com.helium.core.wallet.domain.WalletAuditEventType;
import com.helium.core.wallet.domain.WalletValidationException;
import com.helium.core.wallet.domain.WithdrawalWhitelistEntry;
import com.helium.core.wallet.domain.WithdrawalWhitelistSettings;
import com.helium.core.wallet.infrastructure.AssetRepository;
import com.helium.core.wallet.infrastructure.BlockchainNetworkRepository;
import com.helium.core.wallet.infrastructure.WithdrawalWhitelistEntryRepository;
import com.helium.core.wallet.infrastructure.WithdrawalWhitelistSettingsRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * A user's withdrawal address allowlist.
 *
 * <ul>
 *   <li>Adding an address needs a TOTP code when the user has 2FA on, and the address only becomes
 *       usable after the activation delay (24 hours by default).</li>
 *   <li>With enforcement on, {@link #requireAllowedDestination} refuses any withdrawal whose
 *       destination is not a usable entry. Switching enforcement on is immediate; switching it off
 *       needs a TOTP code (with 2FA on) and only takes effect after the same delay.</li>
 *   <li>Removing an entry is immediate and needs no code: it can only make withdrawals stricter.</li>
 * </ul>
 */
@Service
public class WithdrawalWhitelistService {
    static final int MAX_ENTRIES = 100;

    private final WithdrawalWhitelistEntryRepository entryRepository;
    private final WithdrawalWhitelistSettingsRepository settingsRepository;
    private final AssetRepository assetRepository;
    private final BlockchainNetworkRepository networkRepository;
    private final WithdrawalAddressValidator addressValidator;
    private final WithdrawalSanctionsScreening sanctionsScreening;
    private final WalletIdempotencyLockService lockService;
    private final WalletAuditService auditService;
    private final TotpPort totpPort;
    private final Clock clock;
    private final Duration activationDelay;
    private final boolean forceEnabled;

    public WithdrawalWhitelistService(
        WithdrawalWhitelistEntryRepository entryRepository,
        WithdrawalWhitelistSettingsRepository settingsRepository,
        AssetRepository assetRepository,
        BlockchainNetworkRepository networkRepository,
        WithdrawalAddressValidator addressValidator,
        WithdrawalSanctionsScreening sanctionsScreening,
        WalletIdempotencyLockService lockService,
        WalletAuditService auditService,
        TotpPort totpPort,
        Clock clock,
        @Value("${helium.wallet.whitelist.activation-delay:24h}") Duration activationDelay
    ) {
        this(
            entryRepository, settingsRepository, assetRepository, networkRepository,
            addressValidator, sanctionsScreening, lockService, auditService, totpPort,
            clock, activationDelay, false
        );
    }

    @org.springframework.beans.factory.annotation.Autowired
    public WithdrawalWhitelistService(
        WithdrawalWhitelistEntryRepository entryRepository,
        WithdrawalWhitelistSettingsRepository settingsRepository,
        AssetRepository assetRepository,
        BlockchainNetworkRepository networkRepository,
        WithdrawalAddressValidator addressValidator,
        WithdrawalSanctionsScreening sanctionsScreening,
        WalletIdempotencyLockService lockService,
        WalletAuditService auditService,
        TotpPort totpPort,
        Clock clock,
        @Value("${helium.wallet.whitelist.activation-delay:24h}") Duration activationDelay,
        @Value("${helium.wallet.whitelist.force-enabled:false}") boolean forceEnabled
    ) {
        this.entryRepository = entryRepository;
        this.settingsRepository = settingsRepository;
        this.assetRepository = assetRepository;
        this.networkRepository = networkRepository;
        this.addressValidator = addressValidator;
        this.sanctionsScreening = sanctionsScreening;
        this.lockService = lockService;
        this.auditService = auditService;
        this.totpPort = totpPort;
        this.clock = clock;
        this.activationDelay = activationDelay;
        this.forceEnabled = forceEnabled;
    }

    @Transactional(readOnly = true)
    public WhitelistView view(UUID userId) {
        Instant now = clock.instant();
        WithdrawalWhitelistSettings settings = settingsRepository.findById(userId)
            .orElseGet(() -> WithdrawalWhitelistSettings.defaults(userId, now));
        return toView(settings, entryRepository.findAllByUserIdAndRemovedAtIsNullOrderByCreatedAtAsc(userId), now);
    }

    @Transactional
    public EntryView add(UUID userId, AddEntryCommand command, SecurityContextData securityContext) {
        lockService.lock("wallet:withdrawal-whitelist", userId.toString());
        requireTotpIfEnabled(userId, command.totpCode(), securityContext);
        Asset asset = assetRepository.findById(Asset.normalizeCode(command.asset()))
            .orElseThrow(() -> new WalletValidationException("asset is not registered"));
        BlockchainNetwork network = networkRepository.findById(BlockchainNetwork.normalizeNetworkCode(command.network()))
            .orElseThrow(() -> new WalletValidationException("network is not registered"));
        if (!network.assetCode().equals(asset.code())) {
            throw new WalletValidationException("network does not support asset");
        }
        String address = addressValidator.validate(asset.code(), network.networkCode(), command.address());
        String memo = WithdrawalWhitelistEntry.normalizeMemo(command.memo());
        List<WithdrawalWhitelistEntry> live = entryRepository.findAllByUserIdAndRemovedAtIsNullOrderByCreatedAtAsc(userId);
        if (live.stream().anyMatch(entry -> entry.matches(network.networkCode(), address, memo))) {
            throw new WalletValidationException("address is already on the withdrawal allowlist");
        }
        if (live.size() >= MAX_ENTRIES) {
            throw new WalletValidationException("withdrawal allowlist is full (max " + MAX_ENTRIES + " addresses)");
        }
        sanctionsScreening.requireNotSanctioned(userId, asset.code(), network.networkCode(), address, "allowlist entry");

        Instant now = clock.instant();
        WithdrawalWhitelistEntry entry = entryRepository.save(WithdrawalWhitelistEntry.add(
            userId, asset.code(), network.networkCode(), address, memo, command.label(), now, activationDelay
        ));
        auditService.record(
            WalletAuditEventType.WITHDRAWAL_WHITELIST_ENTRY_ADDED,
            entry.id(),
            userId.toString(),
            network.networkCode() + " " + address + " usable from " + entry.activeFrom()
        );
        return toView(entry, now);
    }

    @Transactional
    public void remove(UUID userId, UUID entryId) {
        lockService.lock("wallet:withdrawal-whitelist", userId.toString());
        WithdrawalWhitelistEntry entry = entryRepository.findById(entryId)
            .filter(candidate -> candidate.userId().equals(userId) && candidate.removedAt() == null)
            .orElseThrow(() -> new WalletValidationException("allowlist entry was not found"));
        entry.remove(clock.instant());
        auditService.record(
            WalletAuditEventType.WITHDRAWAL_WHITELIST_ENTRY_REMOVED,
            entry.id(),
            userId.toString(),
            entry.networkCode() + " " + entry.address()
        );
    }

    @Transactional
    public WhitelistView setEnforcement(UUID userId, boolean enforced, String totpCode, SecurityContextData securityContext) {
        lockService.lock("wallet:withdrawal-whitelist", userId.toString());
        Instant now = clock.instant();
        WithdrawalWhitelistSettings settings = settingsRepository.findById(userId)
            .orElseGet(() -> settingsRepository.save(WithdrawalWhitelistSettings.defaults(userId, now)));
        if (enforced) {
            settings.enable(now);
        } else {
            requireTotpIfEnabled(userId, totpCode, securityContext);
            settings.requestDisable(now, activationDelay);
        }
        auditService.record(
            WalletAuditEventType.WITHDRAWAL_WHITELIST_ENFORCEMENT_CHANGED,
            userId,
            userId.toString(),
            enforced ? "enforcement on" : "enforcement off from " + settings.disableEffectiveAt()
        );
        return toView(settings, entryRepository.findAllByUserIdAndRemovedAtIsNullOrderByCreatedAtAsc(userId), now);
    }

    /**
     * Refuses a withdrawal destination that is not a usable allowlist entry while enforcement is on.
     * {@code address} must already be normalized by {@link WithdrawalAddressValidator}.
     */
    @Transactional
    public void requireAllowedDestination(UUID userId, String networkCode, String address, String memo) {
        Instant now = clock.instant();
        boolean enforced = forceEnabled || settingsRepository.findById(userId)
            .map(settings -> settings.enforcedAt(now))
            .orElse(false);
        if (!enforced) {
            return;
        }
        List<WithdrawalWhitelistEntry> candidates =
            entryRepository.findAllByUserIdAndNetworkCodeAndAddressAndRemovedAtIsNull(userId, networkCode, address);
        if (candidates.stream().anyMatch(entry -> entry.matches(networkCode, address, memo) && entry.usableAt(now))) {
            return;
        }
        if (candidates.stream().anyMatch(entry -> entry.matches(networkCode, address, memo))) {
            throw new WalletValidationException("destination address is on your allowlist but still in its waiting period");
        }
        throw new WalletValidationException("destination address is not on your withdrawal allowlist");
    }

    private void requireTotpIfEnabled(UUID userId, String totpCode, SecurityContextData securityContext) {
        if (!totpPort.isEnabled(userId)) {
            return;
        }
        if (totpCode == null || totpCode.isBlank()) {
            throw new WalletValidationException("totpCode is required because two-factor authentication is on");
        }
        totpPort.verifySensitiveAction(userId, totpCode.trim(), securityContext);
    }

    private WhitelistView toView(WithdrawalWhitelistSettings settings, List<WithdrawalWhitelistEntry> entries, Instant now) {
        boolean enforced = forceEnabled || settings.enforcedAt(now);
        return new WhitelistView(
            enforced,
            enforced ? settings.disableEffectiveAt() : null,
            activationDelay.toSeconds(),
            entries.stream().map(entry -> toView(entry, now)).toList()
        );
    }

    private static EntryView toView(WithdrawalWhitelistEntry entry, Instant now) {
        return new EntryView(
            entry.id(),
            entry.assetCode(),
            entry.networkCode(),
            entry.address(),
            entry.memo(),
            entry.label(),
            entry.createdAt(),
            entry.activeFrom(),
            entry.usableAt(now)
        );
    }

    public record AddEntryCommand(String asset, String network, String address, String memo, String label, String totpCode) {}

    /**
     * @param enforced            withdrawals are currently restricted to usable entries
     * @param enforcementEndsAt   when a requested switch-off takes effect; null when none is pending
     * @param activationDelaySeconds waiting period for new entries and for switching enforcement off
     */
    public record WhitelistView(boolean enforced, Instant enforcementEndsAt, long activationDelaySeconds, List<EntryView> entries) {}

    /** {@code active} is false while the entry is still in its waiting period. */
    public record EntryView(
        UUID id,
        String asset,
        String network,
        String address,
        String memo,
        String label,
        Instant createdAt,
        Instant activeFrom,
        boolean active
    ) {}
}
