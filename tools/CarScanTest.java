package com.ebrah.sentra;

import java.lang.reflect.Method;

public final class CarScanTest {
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
    private static String payload(String raw) throws Exception {
        Method method = CarScan.class.getDeclaredMethod("payload", String.class);
        method.setAccessible(true);
        return (String) method.invoke(null, raw);
    }
    public static void main(String[] args) throws Exception {
        String abs = "00B\r0:590209510300\r1:0951040009FFFF\r\r>";
        String cvt = "0CB\r0:5902CE062F00\r1:40070500400706\r2:00400711004007\r3:12004007130040\r4:07150040072000\r5:40074000400743\r6:00400744004007\r7:46004008260040\r8:08460040084700\r9:40084800400863\rA:00400890004009\rB:47004009620040\rC:09630040096500\rD:40096600400967\rE:00400998004009\rF:990040099B0040\r0:099C0040158600\r1:401588004017F0\r2:0040188E004018\r3:8F004018900040\r4:27650040285700\r5:40285800402859\r6:0040285A0040C0\r7:730040C1000040\r8:C1400040C14100\r9:40C1550040C300\rA:0040D0000040D1\rB:140040D1170040\rC:D1180040D11900\rD:40AAAAAAAAAAAA\r\r>";
        for (String raw : new String[]{abs, abs.replace("\r", "")}) {
            CarScan.Module m = new CarScan.Module(0x740);
            check(CarScan.addUdsCodes(m, payload(raw)), "ABS inválido");
            check(m.codes.size() == 2 && m.codes.get(0).startsWith("C1103-00 · activo ahora guardado") && m.codes.get(1).startsWith("C1104-00 · activo ahora guardado"), "códigos ABS: " + m.codes);
        }
        for (String raw : new String[]{cvt, cvt.replace("\r", "")}) {
            CarScan.Module m = new CarScan.Module(0x7e1);
            check(payload(raw).length() == 0xcb * 2, "longitud CVT");
            check(CarScan.addUdsCodes(m, payload(raw)) && m.codes.size() == 50, "códigos CVT: " + m.codes.size());
            check(m.codes.get(0).startsWith("P062F-00") && m.codes.get(49).startsWith("U1119-00"), "extremos CVT");
        }
        CarScan.Module empty = new CarScan.Module(0x740);
        check(CarScan.addUdsCodes(empty, payload("59020951030000>")) && empty.codes.isEmpty(), "estado cero");
        check(payload("00B0:5902095103002:0951040009FFFF>").isEmpty(), "secuencia incorrecta");
        check(payload("00B0:5902095103001:09510400>").isEmpty(), "respuesta truncada");
        CarScan.Module engine = new CarScan.Module(0x7e0);
        check(CarScan.addEngineCodes(engine, "47010101>", 0x47, "pendiente") && engine.codes.size() == 1 && engine.codes.get(0).startsWith("P0101 · pendiente"), "P0101 pendiente");
        System.out.println("CarScanTest OK");
    }
}
