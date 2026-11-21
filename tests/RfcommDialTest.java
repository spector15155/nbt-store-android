package dev.nbt.workbench;
public class RfcommDialTest {
 public static void main(String[] args) {
  if (RfcommDial.tryMillis(0) != 15_000) throw new AssertionError("first try");
  if (RfcommDial.tryMillis(30_000) != 10_000) throw new AssertionError("capped try");
  if (RfcommDial.tryMillis(39_000) != 1_000) throw new AssertionError("last second");
  if (RfcommDial.tryMillis(39_500) != 0 || RfcommDial.tryMillis(40_000) != 0) throw new AssertionError("window closed");
  if (RfcommDial.tryMillis(40_000, RfcommDial.LISTEN_WINDOW_MS) != 15_000) throw new AssertionError("listen window");
  if (RfcommDial.tryMillis(89_500, RfcommDial.LISTEN_WINDOW_MS) != 0) throw new AssertionError("listen window closed");
  if (RfcommDial.pauseMillis(1) != 700 || RfcommDial.pauseMillis(2) != 1_400 || RfcommDial.pauseMillis(3) != 2_800) throw new AssertionError("pause");
  if (RfcommDial.pauseMillis(8) != 5_000) throw new AssertionError("pause cap");
  if (!RfcommDial.roomForPause(30_000, 1)) throw new AssertionError("30s plus 700ms leaves 9.3s, which is a try");
  if (RfcommDial.roomForPause(39_000, 1)) throw new AssertionError("pause would leave the window");
  String line = RfcommDial.describe(2, 1, null, "bt socket closed, read return: -1");
  if (!line.equals("attempt 2 errorCode=1 channel=none bt socket closed, read return: -1")) throw new AssertionError(line);
  if (RfcommDial.describe(1, null, 5, null).contains("\n")) throw new AssertionError("blank message");
  String longLine = RfcommDial.describe(1, null, 3, "x".repeat(400));
  if (!longLine.startsWith("attempt 1 errorCode=none channel=3 ") || longLine.length() > 220) throw new AssertionError(longLine.length());
  System.out.println("RFCOMM dial schedule passed");
 }
}
