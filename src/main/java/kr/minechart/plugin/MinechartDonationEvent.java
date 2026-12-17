package kr.minechart.plugin;

import java.util.UUID;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

/**
 * 마인차트에서 후원이 확인됐다(계좌이체 입금 확인 등). 후원 리워드는 이 이벤트를 받아 서버 플러그인 · 스크립트에서 지급한다.
 *
 * <p>후원자가 서버에 접속해 있을 때만 난다 — 접속해 있지 않으면 다음 접속 뒤 연결 확인(최대 1분) 때 난다. 후원마다 한 번,
 * 메인 스레드에서 난다. 같은 후원이 두 번 오지 않게 {@link #getDonationId()} 로 거를 수 있다.
 */
public final class MinechartDonationEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();

    private final UUID donationId;
    private final Player player;
    private final int amount;
    private final String method;
    private final String paidAt;

    MinechartDonationEvent(UUID donationId, Player player, int amount, String method, String paidAt) {
        this.donationId = donationId;
        this.player = player;
        this.amount = amount;
        this.method = method;
        this.paidAt = paidAt;
    }

    public UUID getDonationId() {
        return donationId;
    }

    /** 후원할 때 적은(또는 마인차트에 연동된) 닉네임의 접속 중인 플레이어. */
    public Player getPlayer() {
        return player;
    }

    /** 원. */
    public int getAmount() {
        return amount;
    }

    /** {@code bank_transfer} 등. */
    public String getMethod() {
        return method;
    }

    /** ISO-8601 결제 시각. */
    public String getPaidAt() {
        return paidAt;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
