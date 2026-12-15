package net.torroutes;

import android.content.Context;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Localizes the connection and validation messages used by the routing engine. */
final class UiMessages {
    private static final String SEPARATOR = " · ";
    private static final String READY = "Tor подключён" + SEPARATOR;
    private static final String STOPPED = "Tor остановился" + SEPARATOR;
    private static final String RESTORING = "Tor восстанавливает цепочку" + SEPARATOR;
    private static final String BOOTSTRAP = "Tor" + SEPARATOR;
    private static final Pattern RETRY = Pattern.compile("Повтор Tor через (\\d+) с");
    private static final Pattern BRIDGE_ADDRESS = Pattern.compile("Мост в строке (\\d+) должен содержать адрес и порт\\.");
    private static final Pattern BRIDGE_PARAMS = Pattern.compile("Проверь параметры моста в строке (\\d+)\\.");
    private static final Pattern COUNTRY_EXIT = Pattern.compile("Выход ([A-Z]{2})( · строим цепочку| недоступен)");

    private UiMessages() {}

    static String display(Context context, String message) {
        if (message == null || message.isEmpty()) return "";
        switch (message) {
            case "Выбери приложение или добавь сайт в список": return context.getString(R.string.choose_a_rule);
            case "Проверить подключение": return context.getString(R.string.check_connection);
            case "Неизвестная страна выхода": return context.getString(R.string.unknown_exit_country);
            case "Сначала добавь правило для Tor": return context.getString(R.string.exit_rule_required);
            case "Вставь хотя бы один мост.": return context.getString(R.string.bridge_error_empty);
            case "Список мостов слишком длинный.": return context.getString(R.string.bridge_error_long);
            case "Скопируй ответ с мостами.": return context.getString(R.string.bridge_error_copy);
            case "Текст слишком длинный. Скопируй только ответ с мостами.": return context.getString(R.string.bridge_error_text_long);
            case "В тексте не найдено строк мостов.": return context.getString(R.string.bridge_error_no_lines);
            case "Отключено": return context.getString(R.string.status_off);
            case "основные мосты": return context.getString(R.string.status_primary_bridges);
            case "запасные мосты": return context.getString(R.string.status_backup_bridges);
            case "напрямую": return context.getString(R.string.status_direct);
            case "подключение затянулось": return context.getString(R.string.status_timeout);
            case "Сбой запуска · отключи и запусти VPN заново": return context.getString(R.string.status_start_failed);
            case "Переподключаем Tor…": return context.getString(R.string.status_restarting);
            case "Проверь строки мостов в настройках": return context.getString(R.string.status_review_bridges);
            case "Tor не запустился · можно переподключить": return context.getString(R.string.status_tor_failed);
            case "Проверяем выход через Orbot…": return context.getString(R.string.status_orbot_check);
            case "Включи Orbot и переподключи Tor": return context.getString(R.string.status_orbot_start);
            case "Установи Orbot и переподключи Tor": return context.getString(R.string.status_orbot_install);
            case "Ожидаем Orbot · SOCKS5 на порту 9050": return context.getString(R.string.status_orbot_wait);
            case "Ожидаем подтверждение выхода Tor через Orbot": return context.getString(R.string.status_orbot_exit_wait);
            case "Snowflake не запустился · можно переподключить": return context.getString(R.string.status_snowflake_failed);
            case "Восстанавливаем Tor…": return context.getString(R.string.status_restoring);
            case "Перехват трафика остановился · перезапусти VPN": return context.getString(R.string.status_capture_stopped);
            case "выключен": return context.getString(R.string.check_vpn_off);
            case "ожидает VPN": return context.getString(R.string.check_waiting_vpn);
            case "пропущен": return context.getString(R.string.check_skipped);
            case "идёт проверка": return context.getString(R.string.check_running);
            case "повтори после её завершения": return context.getString(R.string.check_wait_completion);
            case "проверка прервана": return context.getString(R.string.check_interrupted);
            case "попробуй ещё раз": return context.getString(R.string.check_retry);
            case "ожидает перехвата трафика": return context.getString(R.string.check_wait_capture);
            case "включён": return context.getString(R.string.check_vpn_on);
            case "ожидает сеть": return context.getString(R.string.check_wait_network);
            case "восстанавливается после смены сети": return context.getString(R.string.check_network_recovery);
            case "цепочка готова": return context.getString(R.string.check_circuit_ready);
            case "проверяем Orbot": return context.getString(R.string.check_checking_orbot);
            case "цепочка ещё не готова": return context.getString(R.string.check_circuit_pending);
            case "состояние изменилось": return context.getString(R.string.check_state_changed);
            case "повтори проверку": return context.getString(R.string.check_repeat);
            case "Orbot подключён": return context.getString(R.string.check_orbot_ready);
            case "Tor Project подтвердил выход": return context.getString(R.string.check_exit_verified);
            case "истекло время ожидания": return context.getString(R.string.check_timed_out);
            case "Tor-выход не подтверждён": return context.getString(R.string.check_exit_unverified);
            case "Через Orbot": return context.getString(R.string.route_orbot);
            case "Tor подключается": return context.getString(R.string.route_tor_connecting);
            case "Соединение Tor не открылось": return context.getString(R.string.route_tor_socket_failed);
            case "Нужно разрешение Android на VPN": return context.getString(R.string.status_permission_needed);
            case "Запускаем VPN…": return context.getString(R.string.status_vpn_starting);
            case "VPN не запустился":
            case "Android не запустил VPN": return context.getString(R.string.status_vpn_failed);
            case "Разрешение VPN отозвано": return context.getString(R.string.status_permission_revoked);
            case "Ожидаем Wi-Fi или мобильную сеть…": return context.getString(R.string.status_network_wait);
            case "Смена сети · восстанавливаем Tor…": return context.getString(R.string.status_network_switch);
            case "Подключаем управление Tor…": return context.getString(R.string.status_connect_control);
            case "Домен неизвестен · правило страны не проверено": return context.getString(R.string.route_domain_uncertain);
            case "Не удалось однозначно определить страну для приложения": return context.getString(R.string.route_country_uncertain);
            case "Tor запускается": return context.getString(R.string.route_tor_starting);
            case "Ожидаем выходной узел": return context.getString(R.string.route_wait_exit);
            case "Подбираем новый выход": return context.getString(R.string.route_find_exit);
            case "Выбор страны доступен во встроенном Tor": return context.getString(R.string.route_builtin_country);
            default:
                return formatted(context, message);
        }
    }

    private static String formatted(Context context, String message) {
        Matcher retry = RETRY.matcher(message);
        if (retry.matches()) return context.getString(R.string.retry_in, Integer.parseInt(retry.group(1)));
        if (message.startsWith(READY)) {
            return context.getString(R.string.status_ready, display(context, message.substring(READY.length())));
        }
        if (message.startsWith(STOPPED)) {
            return context.getString(R.string.status_stopped, display(context, message.substring(STOPPED.length())));
        }
        if (message.startsWith(RESTORING)) {
            return context.getString(R.string.status_restoring_circuit, display(context, message.substring(RESTORING.length())));
        }
        if (message.startsWith(BOOTSTRAP)) {
            String[] parts = message.substring(BOOTSTRAP.length()).split(SEPARATOR, 2);
            if (parts.length == 2) return BOOTSTRAP + display(context, parts[0]) + SEPARATOR + display(context, parts[1]);
        }
        Matcher match = BRIDGE_ADDRESS.matcher(message);
        if (match.matches()) return context.getString(R.string.bridge_error_address, Integer.parseInt(match.group(1)));
        match = BRIDGE_PARAMS.matcher(message);
        if (match.matches()) return context.getString(R.string.bridge_error_params, Integer.parseInt(match.group(1)));
        match = COUNTRY_EXIT.matcher(message);
        if (match.matches()) {
            return context.getString(message.endsWith("недоступен") ? R.string.route_country_unavailable
                    : R.string.route_building_country, match.group(1));
        }
        return message;
    }
}
