package os.kei.hyper.home.xposed.fixture;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.util.Pair;
import java.util.*;

/** Obfuscated host with a live list and a separate index that only a forced refresh repairs. */
public final class GlobalHost {
  public static class Resource {
    public String id, path;
    public String getLocalId() { return id; }
    public String getTitle() { return "Name " + id; }
    public String getHash() { return "hash-" + id; }
    public void setDownloadPath(String value) { path = value; }
  }
  public static class RelatedResource {}
  public static class ResourceContext {
    final String code;
    ResourceContext(String code) { this.code = code; }
    public String getResourceCode() { return code; }
  }
  public static class ResourceResolver { ResourceResolver(Resource r, ResourceContext c) {} }
  public static class TrackInfo {}
  public static class ApplyThemeInfo {
    public Set<String> codes = new HashSet<>(), ignored;
    public boolean progress = true;
    public String type, message;
    public TrackInfo track;
    public Set<String> getRelatedCodeSet() { return codes; }
    public Set<String> getIgnoreCodeSet() { return ignored; }
    public ApplyThemeInfo setIgnoreCodeSet(Set<String> v) { ignored = v; return this; }
    public boolean isShowProgress() { return progress; }
    public void setShowProgress(boolean v) { progress = v; }
    public String getThemeUsingType() { return type; }
    public ApplyThemeInfo setThemeUsingType(String v) { type = v; return this; }
    public String getApplyThemeMessage() { return message; }
    public ApplyThemeInfo setApplyThemeMessage(String v) { message = v; return this; }
    public TrackInfo getTrackInfo() { return track; }
    public void setTrackInfo(TrackInfo v) { track = v; }
  }
  public static class A {
    static A a() { return new A(); }
    B b() { return new B(); }
    static Context c() { return null; }
  }
  public static class B {
    ResourceContext d(String code) { return new ResourceContext(code); }
    C e(ResourceContext ctx) { return new C(ctx.code); }
  }
  public static class C {
    final String code;
    C(String code) { this.code = code; }
    D f() { return code.equals("icons") ? icons : theme; }
  }
  public static D icons, theme;
  public static final List<String> refreshed = new ArrayList<>();
  public static class D {
    public Resource cached, disk;
    public int extraListItems = 0;
    public boolean deleteResult = true;
    public Throwable listError;
    final String code;
    public D(String code) { this.code = code; }
    Resource g(String id) {
      if (!Thread.holdsLock(D.this)) throw new AssertionError("unlocked lookup");
      return cached != null && id.equals(cached.id) ? cached : new Resource();
    }
    List<Resource> h(boolean force, boolean b, boolean c) throws Throwable {
      if (b || c) throw new AssertionError();
      if (listError != null) throw listError;
      if (force) { refreshed.add(code); cached = disk; }
      return new AbstractList<Resource>() {
        public int size() { return (cached == null ? 0 : 1) + extraListItems; }
        public Resource get(int index) {
          if (!Thread.holdsLock(D.this)) throw new AssertionError("unsafe iteration");
          if (cached != null && index == 0) return cached;
          Resource r = new Resource();
          r.id = "extra-" + index;
          return r;
        }
      };
    }
    boolean i(List<Resource> rows, boolean async) {
      if (async || rows.size() != 1 || rows.get(0) != disk) throw new AssertionError();
      if (!deleteResult) return false;
      disk = theme.disk = null;
      return true;
    }
  }
  public static class E {
    E(ResourceContext ctx) { if (!ctx.code.equals("theme")) throw new AssertionError(); }
    void j(C c) { if (c.f() != theme) throw new AssertionError(); }
    String k(Resource r) {
      if (r.path.isEmpty()) return null;
      theme.disk = r;
      r.id = "parent";
      icons.disk = new Resource();
      icons.disk.id = "child";
      // Real Global basemodule.unzip.g.E returns null on normal imports and populates r.id.
      return null;
    }
  }
  public static class F { G l(Resource r, Map<?, ?> args) { return null; } }
  public static class G { G(int code) {} }
  public enum DrmResult { DRM_SUCCESS }
  static DrmResult m(ResourceContext ctx, F service, Resource r) { return null; }
  static Resource n(Resource r, ResourceContext ctx) { return theme.cached; }
  public static class H {
    Set<?> codes;
    static Set<?> ignored;
    Resource resource;
    Pair<?, ?> o(Context ctx, String a, String b) { return null; }
  }
  public interface I {}
  public interface J { void changed(Object value); }
  public static class K {
    public J observer;
    void p(J value) { if (observer == value) observer = null; }
    void observe(I owner, J value) { observer = value; }
  }
  public static class L extends K { L() {} }
  public static class ThemeDetailActivity extends Activity implements I {
    public boolean finished = false;
    ResourceContext ctx;
    void q(String code) {}
    @Override public void finish() { finished = true; }
  }
  public static class Base { ThemeDetailActivity other; }
  public static class M extends Base { ThemeDetailActivity host; Resource resource; }
  public static class N extends M {
    Resource r(Intent intent) { return null; }
    void s() {}
  }
  public static class O {
    O(Context ctx, ResourceContext rc, Resource res, ApplyThemeInfo info, L live) {}
    void onPreExecute() { started.run(); }
  }
  public static Runnable started;
  public static int applyInvocations;
  static void t(Context ctx, ResourceContext rc, Resource res, ApplyThemeInfo info, Runnable action, L live) {
    applyInvocations++;
    if (info.progress || !rc.code.equals("icons") || action != null) throw new AssertionError();
    if (started != null) new O(ctx, rc, res, info, live).onPreExecute();
  }
}
