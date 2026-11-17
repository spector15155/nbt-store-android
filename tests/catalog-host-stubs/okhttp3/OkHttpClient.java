package okhttp3;
import java.io.*;
public class OkHttpClient {
 public static class Builder { public Builder followRedirects(boolean b){return this;} public Builder followSslRedirects(boolean b){return this;} public Builder callTimeout(long n,java.util.concurrent.TimeUnit u){return this;} public OkHttpClient build(){return new OkHttpClient();} }
 public Call newCall(Request r){return new Call();}
}
