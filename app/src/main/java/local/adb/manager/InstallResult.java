package local.adb.manager;

import java.io.IOException;
import java.util.regex.Pattern;

final class InstallResult {
    private static final Pattern SUCCESS = Pattern.compile("(?m)^Success(?:\\s*$|:\\s)");
    private static final Pattern FAILURE = Pattern.compile("(?im)^\\s*(Failure|Error|Exception|INSTALL_FAILED|INSTALL_PARSE_FAILED)\\b|INSTALL_(?:FAILED|PARSE_FAILED)_");

    static String confirmed(String response) throws IOException {
        if (response.isEmpty()) throw new IOException("Android no confirmó la instalación.");
        if (FAILURE.matcher(response).find() || !SUCCESS.matcher(response).find())
            throw new IOException(response);
        return response;
    }

    static String exit(String report, String marker) throws IOException {
        int position = report.lastIndexOf(marker);
        if (position < 0) throw new IOException(report.isEmpty() ? "El destino no confirmó el resultado." : report);
        String message = report.substring(0, position).trim();
        String code = report.substring(position + marker.length()).trim();
        if (!code.equals("0")) throw new IOException(message.isEmpty() ? "Android rechazó la operación (salida " + code + ")." : message);
        return message;
    }

    static int percent(long sent, long total) {
        return total <= 0 ? -1 : (int)Math.min(100, 100d * sent / total);
    }
}
