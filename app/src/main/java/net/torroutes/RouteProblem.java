package net.torroutes;

import java.io.IOException;
import java.net.SocketTimeoutException;

/** Only fixed labels are shown. Exception text can include destinations and credentials. */
enum RouteProblem {
    TIMEOUT(R.string.check_timed_out, R.string.hint_timeout),
    REFUSED(R.string.failure_refused, R.string.hint_refused),
    UNREACHABLE(R.string.failure_unreachable, R.string.hint_unreachable),
    DENIED(R.string.failure_denied, R.string.hint_denied),
    COUNTRY(R.string.failure_country, R.string.hint_country),
    ORBOT(R.string.failure_orbot, R.string.hint_orbot),
    BUSY(R.string.failure_busy, R.string.hint_busy),
    PENDING(R.string.route_tor_connecting, R.string.hint_tor),
    UNKNOWN(R.string.route_tor_socket_failed, R.string.hint_other);

    final int title;
    final int advice;

    RouteProblem(int title, int advice) {
        this.title = title;
        this.advice = advice;
    }

    static RouteProblem opening(IOException error) {
        if (error instanceof SocketTimeoutException) return TIMEOUT;
        if (error instanceof ExternalTor.ProxyUnavailable) return ORBOT;
        if (error instanceof TorEngine.ExitCountryFailure) return COUNTRY;
        if (error instanceof TorEngine.SocksFailure) {
            switch (((TorEngine.SocksFailure) error).code) {
                case 2: return DENIED;
                case 3: case 4: return UNREACHABLE;
                case 5: return REFUSED;
                case 6: return TIMEOUT;
                default: break;
            }
        }
        return UNKNOWN;
    }
}
