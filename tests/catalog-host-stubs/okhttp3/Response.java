package okhttp3;
import java.io.*;
public class Response implements Closeable { public int code(){return 200;} public String header(String n){return null;} public boolean isSuccessful(){return true;} public ResponseBody body(){return new ResponseBody();} public void close(){} }
