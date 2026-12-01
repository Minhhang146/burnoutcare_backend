import com.sun.net.httpserver.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import weka.classifiers.Classifier;
import weka.core.*;

public class BurnoutServer {
  static final String[] NAMES = {"Ap_luc","Gio_ngu","Gio_hoc_ngoai","Gio_giai_tri","The_duc","NN1_Thi_cu","NN2_Lich_hoc","NN3_Ap_luc_GD","NN4_Bai_tap","NN5_Xao_nhang","NN6_Viec_GD"};
  static final int[] MIN = {0,1,1,1,0,1,1,1,1,1,1}, MAX = {5,4,4,4,3,5,5,5,5,5,5};
  static final String[] CLASSES = {"Thap","Trung_binh","Cao"};
  static final String ID = "WEKA_RF200_LR20_CB";
  static Classifier classifier;
  static Instances header;
  static final Path ROOT = Path.of("Frontend");
  public static void main(String[] args) throws Exception {
    Object[] objects = SerializationHelper.readAll("model/BurnoutCare_SoftVoting_RF200_LR20_FINAL.model");
    if (objects.length == 0 || !(objects[0] instanceof Classifier)) throw new IOException("Invalid classifier");
    classifier = (Classifier) objects[0];
    try (BufferedReader r = Files.newBufferedReader(Path.of("model/header.arff"))) { header = new Instances(r); }
    header.setClassIndex(11);
    if (header.numAttributes()!=12 || !header.classAttribute().name().equals("Nguy_co") || !header.classAttribute().isNominal() || header.numClasses()!=3) throw new IOException("Invalid schema");
    for(int i=0;i<11;i++) if(!header.attribute(i).name().equals(NAMES[i]) || !header.attribute(i).isNumeric()) throw new IOException("Invalid feature " + i);
    for(int i=0;i<3;i++) if(!header.classAttribute().value(i).equals(CLASSES[i])) throw new IOException("Invalid class order");
    if(objects.length>1 && objects[1] instanceof Instances){ Instances saved=(Instances)objects[1]; if(!header.equalHeaders(saved)) throw new IOException("Model/header mismatch: "+header.equalHeadersMsg(saved)); }
    // Verify inference before declaring readiness. Synthetic inputs only.
    predict(new int[]{3,2,3,3,1,3,3,3,3,3,3});
    int port=Integer.parseInt(System.getenv().getOrDefault("PORT","8000"));
    String host=System.getenv().getOrDefault("HOST","127.0.0.1");
    HttpServer server=HttpServer.create(new InetSocketAddress(host,port),0);
    server.createContext("/api/analyze", BurnoutServer::analyze);
    server.createContext("/api/health", e -> { if(!e.getRequestMethod().equals("GET")){send(e,405,"{\"error\":\"method\"}");return;} send(e,200,"{\"status\":\"ready\",\"model_id\":\""+ID+"\"}"); });
    server.createContext("/", e -> send(e,404,"{\"error\":\"not_found\"}"));
    server.start(); System.out.println("BurnoutCare WEKA ready: http://"+host+":"+port);
  }
  static synchronized double[] predict(int[] x) throws Exception {
    double[] v = new double[12]; for(int i=0;i<11;i++) v[i]=x[i]; v[11]=Utils.missingValue();
    Instance instance=new DenseInstance(1.0,v); instance.setDataset(header);
    double[] p=classifier.distributionForInstance(instance);
    if(p.length!=3) throw new IOException("Invalid distribution");
    double sum=0; for(double d:p){if(!Double.isFinite(d)||d<0||d>1) throw new IOException("Invalid probability");sum+=d;}
    if(Math.abs(sum-1)>1e-6) throw new IOException("Invalid probability sum"); return p;
  }
  static void analyze(HttpExchange e) throws IOException {
    if(!e.getRequestMethod().equals("POST")){send(e,405,"{\"error\":\"method\"}");return;}
    String ct=e.getRequestHeaders().getFirst("Content-Type");
    if(ct==null||!ct.toLowerCase(Locale.ROOT).startsWith("application/x-www-form-urlencoded")){send(e,415,"{\"error\":\"content_type\"}");return;}
    int[] x=new int[11];
    try {
      byte[] b=e.getRequestBody().readNBytes(4097); if(b.length>4096) throw new IllegalArgumentException();
      Map<String,String> m=new HashMap<>();
      for(String part:new String(b,StandardCharsets.UTF_8).split("&")){String[] kv=part.split("=",2);if(kv.length!=2||m.put(URLDecoder.decode(kv[0],StandardCharsets.UTF_8),URLDecoder.decode(kv[1],StandardCharsets.UTF_8))!=null)throw new IllegalArgumentException();}
      if(m.size()!=11)throw new IllegalArgumentException();
      for(int i=0;i<11;i++){x[i]=Integer.parseInt(m.get(NAMES[i]));if(x[i]<MIN[i]||x[i]>MAX[i])throw new IllegalArgumentException();}
    } catch(RuntimeException ex){send(e,400,"{\"error\":\"invalid_features\"}");return;}
    try {
      double[] p=predict(x); int k=Utils.maxIndex(p);
      String json=String.format(Locale.ROOT,"{\"thanh_cong\":true,\"model_id\":\"%s\",\"du_bao_ai\":{\"muc_nguy_co\":%d,\"do_tin_cay\":%.2f,\"xac_suat_chi_tiet\":{\"Bình thường (Thấp)\":%.2f,\"Nguy cơ Trung bình\":%.2f,\"Nguy cơ Kiệt sức Cao\":%.2f}}}",ID,k,p[k]*100,p[0]*100,p[1]*100,p[2]*100);
      send(e,200,json);
    } catch(Exception ex){System.err.println("Inference failed: "+ex.getClass().getSimpleName());send(e,503,"{\"error\":\"inference_unavailable\"}");}
  }
  static void staticFile(HttpExchange e) throws IOException {
    if(!e.getRequestMethod().equals("GET")){send(e,405,"{\"error\":\"method\"}");return;}
    String name=switch(e.getRequestURI().getPath()){case "/", "/index.html" -> "index.html";case "/main.js" -> "main.js";case "/style.css" -> "style.css";default -> null;};
    if(name==null){send(e,404,"{\"error\":\"not_found\"}");return;}
    byte[] b=Files.readAllBytes(ROOT.resolve(name)); e.getResponseHeaders().set("Content-Type",name.endsWith(".js")?"text/javascript; charset=utf-8":name.endsWith(".css")?"text/css; charset=utf-8":"text/html; charset=utf-8");e.sendResponseHeaders(200,b.length);try(OutputStream out=e.getResponseBody()){out.write(b);}
  }
  static void send(HttpExchange e,int status,String body)throws IOException{byte[] b=body.getBytes(StandardCharsets.UTF_8);e.getResponseHeaders().set("Content-Type","application/json; charset=utf-8");e.getResponseHeaders().set("Cache-Control","no-store");e.sendResponseHeaders(status,b.length);try(OutputStream out=e.getResponseBody()){out.write(b);}}
}
