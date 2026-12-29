package app.opener;

import android.opengl.GLES30;
import android.opengl.GLSurfaceView;
import android.opengl.Matrix;
import app.opener.formats.Mesh;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.List;
import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

/**
 * Draws a mesh. Surface normals come from screen-space derivatives, so files with missing or flipped normals and
 * inconsistent winding still look right, and no normals have to be stored.
 */
final class ModelRenderer implements GLSurfaceView.Renderer {
    private static final String VERTEX = "#version 300 es\n"
            + "layout(location=0) in vec3 position; layout(location=1) in vec4 color;\n"
            + "uniform mat4 view, projection; uniform float pointSize;\n"
            + "out highp vec3 at; out vec4 tint; out vec3 corner;\n"
            + "void main() {\n"
            + "  vec4 p = view * vec4(position, 1.0);\n"
            + "  at = p.xyz; tint = color; gl_Position = projection * p; gl_PointSize = pointSize;\n"
            + "  int i = gl_VertexID % 3;\n"
            + "  corner = vec3(i == 0, i == 1, i == 2);\n"
            + "}\n";
    private static final String FRAGMENT = "#version 300 es\n"
            + "precision highp float;\n"
            + "in highp vec3 at; in vec4 tint; in vec3 corner; out vec4 result;\n"
            + "uniform bool solid, edges;\n"
            + "void main() {\n"
            + "  vec3 c = tint.rgb;\n"
            + "  if (solid) {\n"
            + "    vec3 n = cross(dFdx(at), dFdy(at));\n"
            + "    float len = length(n);\n"
            + "    n = len > 0.0 ? n / len : vec3(0.0, 0.0, 1.0);\n"
            + "    float key = max(dot(n, normalize(vec3(0.4, 0.6, 0.8))), 0.0);\n"
            + "    float fill = max(dot(n, normalize(vec3(-0.6, -0.2, 0.7))), 0.0);\n"
            + "    c *= 0.22 + 0.72 * key + 0.22 * fill;\n"
            + "    if (edges) {\n"
            + "      vec3 d = corner / fwidth(corner);\n"
            + "      c = mix(vec3(0.05), c, clamp(min(d.x, min(d.y, d.z)) - 0.3, 0.0, 1.0));\n"
            + "    }\n"
            + "  }\n"
            + "  result = vec4(c, 1.0);\n"
            + "}\n";

    private static final class Part {
        int mode, count, positions, colors;
    }

    private final Mesh mesh;
    private final float[] center = new float[3];
    private final float scale;
    private final boolean flat;
    private final List<Part> parts = new ArrayList<>();
    private int program;
    private float aspect = 1;

    volatile boolean edges;
    // Camera state, shared between the UI and GL threads.
    private final float[] rotation = new float[16];
    private float panX, panY, zoom;

    ModelRenderer(Mesh mesh) {
        this.mesh = mesh;
        double sum = 0;
        for (int i = 0; i < 3; i++) {
            center[i] = (mesh.min[i] + mesh.max[i]) / 2;
            sum += Math.pow((double) mesh.max[i] - mesh.min[i], 2);
        }
        double size = Math.sqrt(sum);
        scale = size > 0 ? (float) (2 / size) : 1; // fits in a unit sphere
        flat = mesh.max[2] - mesh.min[2] < size * 1e-4;
        reset();
    }

    synchronized void reset() {
        Matrix.setIdentityM(rotation, 0);
        if (!flat) { // flat drawings are viewed from above, solids at an angle
            Matrix.rotateM(rotation, 0, 25, 1, 0, 0);
            Matrix.rotateM(rotation, 0, -35, 0, 1, 0);
            if (!mesh.yUp) Matrix.rotateM(rotation, 0, -90, 1, 0, 0);
        }
        panX = panY = 0;
        zoom = 1;
    }

    synchronized void rotate(float dx, float dy) {
        float[] turn = new float[16], result = new float[16];
        Matrix.setIdentityM(turn, 0);
        Matrix.rotateM(turn, 0, dy * 250, 1, 0, 0);
        Matrix.rotateM(turn, 0, dx * 250, 0, 1, 0);
        Matrix.multiplyMM(result, 0, turn, 0, rotation, 0);
        System.arraycopy(result, 0, rotation, 0, 16);
    }

    synchronized void pan(float dx, float dy) {
        float k = 2.4f / zoom;
        panX += dx * k;
        panY -= dy * k;
    }

    synchronized void zoom(float factor) {
        zoom = Math.max(0.2f, Math.min(200, zoom * factor));
    }

    @Override public void onSurfaceCreated(GL10 gl, EGLConfig config) {
        program = GLES30.glCreateProgram();
        GLES30.glAttachShader(program, shader(GLES30.GL_VERTEX_SHADER, VERTEX));
        GLES30.glAttachShader(program, shader(GLES30.GL_FRAGMENT_SHADER, FRAGMENT));
        GLES30.glLinkProgram(program);
        parts.clear();
        upload(mesh.triangles, GLES30.GL_TRIANGLES);
        upload(mesh.lines, GLES30.GL_LINES);
        upload(mesh.points, GLES30.GL_POINTS);
        GLES30.glEnable(GLES30.GL_DEPTH_TEST);
        GLES30.glClearColor(0.13f, 0.15f, 0.18f, 1);
    }

    private static int shader(int type, String source) {
        int s = GLES30.glCreateShader(type);
        GLES30.glShaderSource(s, source);
        GLES30.glCompileShader(s);
        int[] ok = new int[1];
        GLES30.glGetShaderiv(s, GLES30.GL_COMPILE_STATUS, ok, 0);
        if (ok[0] == 0) throw new IllegalStateException(GLES30.glGetShaderInfoLog(s));
        return s;
    }

    private void upload(Mesh.Batch batch, int mode) {
        FloatBuffer xyz = null;
        for (Mesh.Chunk c : batch.chunks) {
            int n = c.count * 3;
            if (xyz == null || xyz.capacity() < n) {
                xyz = ByteBuffer.allocateDirect(n * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
            }
            xyz.clear();
            // Centring on the CPU keeps precision for models far away from the origin.
            for (int i = 0; i < n; i++) xyz.put((c.xyz[i] - center[i % 3]) * scale);
            xyz.flip();
            int[] ids = new int[2];
            GLES30.glGenBuffers(2, ids, 0);
            Part p = new Part();
            p.mode = mode;
            p.count = c.count;
            p.positions = ids[0];
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, ids[0]);
            GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, n * 4, xyz, GLES30.GL_STATIC_DRAW);
            if (c.colors != null) {
                p.colors = ids[1];
                GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, ids[1]);
                GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, c.count * 4, IntBuffer.wrap(c.colors, 0, c.count),
                        GLES30.GL_STATIC_DRAW);
            }
            parts.add(p);
        }
    }

    @Override public void onSurfaceChanged(GL10 gl, int w, int h) {
        GLES30.glViewport(0, 0, w, h);
        aspect = w / (float) Math.max(1, h);
    }

    @Override public void onDrawFrame(GL10 gl) {
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT | GLES30.GL_DEPTH_BUFFER_BIT);
        float[] projection = new float[16], move = new float[16], view = new float[16];
        synchronized (this) {
            // Zooming narrows the field of view, so the camera never enters the model.
            float near = 3, far = 7, distance = 5, half = near * 0.23f / zoom / Math.min(1, aspect);
            Matrix.frustumM(projection, 0, -half * aspect, half * aspect, -half, half, near, far);
            Matrix.setIdentityM(move, 0);
            Matrix.translateM(move, 0, panX, panY, -distance);
            Matrix.multiplyMM(view, 0, move, 0, rotation, 0);
        }
        GLES30.glUseProgram(program);
        GLES30.glUniformMatrix4fv(at("view"), 1, false, view, 0);
        GLES30.glUniformMatrix4fv(at("projection"), 1, false, projection, 0);
        GLES30.glUniform1f(at("pointSize"), 3);
        GLES30.glUniform1i(at("edges"), edges ? 1 : 0);
        GLES30.glLineWidth(2);
        for (Part p : parts) {
            GLES30.glUniform1i(at("solid"), p.mode == GLES30.GL_TRIANGLES ? 1 : 0);
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, p.positions);
            GLES30.glEnableVertexAttribArray(0);
            GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 0, 0);
            if (p.colors != 0) {
                GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, p.colors);
                GLES30.glEnableVertexAttribArray(1);
                GLES30.glVertexAttribPointer(1, 4, GLES30.GL_UNSIGNED_BYTE, true, 0, 0);
            } else {
                int c = Mesh.DEFAULT_COLOR;
                GLES30.glDisableVertexAttribArray(1);
                GLES30.glVertexAttrib4f(1, (c & 255) / 255f, (c >> 8 & 255) / 255f, (c >> 16 & 255) / 255f, 1);
            }
            GLES30.glDrawArrays(p.mode, 0, p.count);
        }
    }

    private int at(String uniform) {
        return GLES30.glGetUniformLocation(program, uniform);
    }
}
