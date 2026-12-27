package os.kei.hyper.home.xposed.fixture;

import android.app.Activity;
import android.content.Context;
import android.util.Pair;

/** A separate package keeps constructor accessibility meaningful to the runtime. */
public final class FoldHost {
  public static class Resource {
    public String getLocalId() { return "local"; }
  }
  public static class RelatedResource {}
  public static class A {
    public B getNewResourceContext() { return null; }
    public String getResourceCode() { return "icons"; }
  }
  public static class B {}
  public static class C {
    C(A context) {}
    D a() { return null; }
  }
  public static class D {
    Resource b(String id) { return null; }
    Resource c(int id) { return null; }
  }
  public static class E {
    F d(Resource r, int i, String s, boolean b) { return null; }
  }
  public static class F { F(int result) {} }
  public static class G {
    static G e() { return null; }
    H f() { return null; }
  }
  public static class H { A g(String code) { return null; } }
  public static class ResourceResolver { ResourceResolver(Resource r, A context) {} }
  public static class ThemeStatus {
    public int status;
    public final String token;
    ThemeStatus(String token) { this.token = token; }
  }
  public interface I { void h(Object value); }
  public interface J {}
  public static class LiveData {
    void i(I observer) {}
    void j(J owner, I observer) { observer.h(((K) this).value); }
  }
  public static class K extends LiveData {
    final Object value;
    K(Object value) { this.value = value; }
  }
  public static class ThemeDetailActivity extends Activity implements J {
    void k(Resource r, String s, boolean b) {}
  }
  public enum DrmResult { OK }
  static DrmResult l(A a, C c, E e, Resource r) { return null; }
  static Resource m(Resource r, B b) { return null; }
  static void n(Activity a, String s, Resource r, int i, int j, boolean b, K k,
                boolean related, boolean x, boolean y, boolean z) {}
  Pair o(Context c, String s, String t) { return null; }
  static Context p() { return null; }
}
