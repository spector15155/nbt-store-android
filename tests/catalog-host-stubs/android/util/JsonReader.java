package android.util;
import java.io.*;
public class JsonReader implements Closeable {
 public JsonReader(Reader r){} public void beginArray() throws IOException{} public boolean hasNext() throws IOException{return false;}
 public void beginObject() throws IOException{} public String nextName() throws IOException{return "";} public String nextString() throws IOException{return "";}
 public JsonToken peek() throws IOException{return JsonToken.NULL;} public void nextNull() throws IOException{} public boolean nextBoolean() throws IOException{return false;}
 public long nextLong() throws IOException{return 0;} public void skipValue() throws IOException{} public void endObject() throws IOException{} public void endArray() throws IOException{} public void close() throws IOException{}
}
