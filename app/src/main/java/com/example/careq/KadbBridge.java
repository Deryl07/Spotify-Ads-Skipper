package com.example.careq;

import com.flyfishxu.kadb.AdbShellResponse;
import com.flyfishxu.kadb.Kadb;

public final class KadbBridge {

    private KadbBridge() {
    }

    public static void pair(String host, int port, String pairingCode) throws Exception {
        Kadb.Companion.pair(host, port, pairingCode);
    }

    public static int runShell(String host, int port, String command) throws Exception {
        Kadb kadb = Kadb.Companion.create(host, port);
        try {
            AdbShellResponse response = kadb.shell(command);
            return response.getExitCode();
        } finally {
            try {
                kadb.close();
            } catch (Exception ignored) {
            }
        }
    }
}
