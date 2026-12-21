#include "mods/model_importer.h"

#include <algorithm>
#include <array>
#include <cctype>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <filesystem>
#include <fstream>
#include <limits>
#include <map>
#include <memory>
#include <sstream>
#include <unordered_map>
#include <unordered_set>

#include "core/log.h"
#include "core/storage.h"
#include "kernel/disc.h"

namespace fs = std::filesystem;

namespace br::jni {
// Implemented in engine/core/jni_bridge.cpp on Android (uses BitmapFactory); stubbed on desktop.
bool DecodeImageRgba(const uint8_t* encoded, size_t len, int target_dim, std::vector<uint8_t>& out_rgba);
}  // namespace br::jni

namespace br::mods {

namespace {

constexpr float kPi = 3.14159265358979323846f;
constexpr uint32_t kHsdBias = 0x20u;
constexpr uint32_t kMaxTriangles = 20000u;
constexpr uint32_t kMaxBonesPerPobj = 10u;
constexpr uint32_t kMaxTrisPerStrip = 250u;  // 750 verts << int16_t max (32767); keeps draw calls low on mobile GPUs

// ------------------------------------------------------------ Math Helpers

struct Vec2 { float x = 0, y = 0; };
struct Vec3 { float x = 0, y = 0, z = 0; };
struct Mat4 { float m[4][4] = {{1,0,0,0},{0,1,0,0},{0,0,1,0},{0,0,0,1}}; };

Vec3 operator+(Vec3 a, Vec3 b) { return {a.x + b.x, a.y + b.y, a.z + b.z}; }
Vec3 operator-(Vec3 a, Vec3 b) { return {a.x - b.x, a.y - b.y, a.z - b.z}; }
Vec3 operator*(Vec3 a, float s) { return {a.x * s, a.y * s, a.z * s}; }

Vec3 Cross(Vec3 a, Vec3 b) {
    return {a.y * b.z - a.z * b.y, a.z * b.x - a.x * b.z, a.x * b.y - a.y * b.x};
}

Vec3 Normalize(Vec3 v) {
    float l = std::sqrt(v.x * v.x + v.y * v.y + v.z * v.z);
    return l > 1e-6f ? Vec3{v.x / l, v.y / l, v.z / l} : Vec3{0.0f, 1.0f, 0.0f};
}

Mat4 Mul(const Mat4& a, const Mat4& b) {
    Mat4 c{};
    for (int i = 0; i < 4; ++i)
        for (int j = 0; j < 4; ++j) {
            float s = 0;
            for (int k = 0; k < 4; ++k) s += a.m[i][k] * b.m[k][j];
            c.m[i][j] = s;
        }
    return c;
}

Mat4 MakeTrsEuler(Vec3 t, Vec3 r, Vec3 s) {
    float cx = std::cos(r.x), sx = std::sin(r.x);
    float cy = std::cos(r.y), sy = std::sin(r.y);
    float cz = std::cos(r.z), sz = std::sin(r.z);
    float r00 = cy * cz;
    float r01 = cz * sx * sy - cx * sz;
    float r02 = cx * cz * sy + sx * sz;
    float r10 = cy * sz;
    float r11 = cx * cz + sx * sy * sz;
    float r12 = cx * sy * sz - cz * sx;
    float r20 = -sy;
    float r21 = cy * sx;
    float r22 = cx * cy;
    Mat4 o{};
    o.m[0][0] = r00 * s.x; o.m[0][1] = r01 * s.y; o.m[0][2] = r02 * s.z; o.m[0][3] = t.x;
    o.m[1][0] = r10 * s.x; o.m[1][1] = r11 * s.y; o.m[1][2] = r12 * s.z; o.m[1][3] = t.y;
    o.m[2][0] = r20 * s.x; o.m[2][1] = r21 * s.y; o.m[2][2] = r22 * s.z; o.m[2][3] = t.z;
    o.m[3][0] = 0; o.m[3][1] = 0; o.m[3][2] = 0; o.m[3][3] = 1;
    return o;
}

Mat4 MakeTrsQuat(Vec3 t, float qx, float qy, float qz, float qw, Vec3 s) {
    float n = std::sqrt(qx * qx + qy * qy + qz * qz + qw * qw);
    if (n > 1e-6f) { qx /= n; qy /= n; qz /= n; qw /= n; }
    else { qx = qy = qz = 0; qw = 1; }
    float xx = qx * qx, yy = qy * qy, zz = qz * qz;
    float xy = qx * qy, xz = qx * qz, yz = qy * qz;
    float wx = qw * qx, wy = qw * qy, wz = qw * qz;
    Mat4 o{};
    o.m[0][0] = (1 - 2 * (yy + zz)) * s.x; o.m[0][1] = 2 * (xy - wz) * s.y;       o.m[0][2] = 2 * (xz + wy) * s.z;       o.m[0][3] = t.x;
    o.m[1][0] = 2 * (xy + wz) * s.x;       o.m[1][1] = (1 - 2 * (xx + zz)) * s.y; o.m[1][2] = 2 * (yz - wx) * s.z;       o.m[1][3] = t.y;
    o.m[2][0] = 2 * (xz - wy) * s.x;       o.m[2][1] = 2 * (yz + wx) * s.y;       o.m[2][2] = (1 - 2 * (xx + yy)) * s.z; o.m[2][3] = t.z;
    o.m[3][0] = 0; o.m[3][1] = 0; o.m[3][2] = 0; o.m[3][3] = 1;
    return o;
}

// Invert affine 4x4 matrix (top-left 3x3 + translation)
Mat4 InvertAffine(const Mat4& a) {
    float a00 = a.m[0][0], a01 = a.m[0][1], a02 = a.m[0][2];
    float a10 = a.m[1][0], a11 = a.m[1][1], a12 = a.m[1][2];
    float a20 = a.m[2][0], a21 = a.m[2][1], a22 = a.m[2][2];
    float c00 = a11 * a22 - a12 * a21;
    float c01 = -(a10 * a22 - a12 * a20);
    float c02 = a10 * a21 - a11 * a20;
    float det = a00 * c00 + a01 * c01 + a02 * c02;
    Mat4 inv{};
    if (std::fabs(det) < 1e-8f) return inv;
    float id = 1.0f / det;
    inv.m[0][0] = c00 * id;
    inv.m[0][1] = -(a01 * a22 - a02 * a21) * id;
    inv.m[0][2] = (a01 * a12 - a02 * a11) * id;
    inv.m[1][0] = c01 * id;
    inv.m[1][1] = (a00 * a22 - a02 * a20) * id;
    inv.m[1][2] = -(a00 * a12 - a02 * a10) * id;
    inv.m[2][0] = c02 * id;
    inv.m[2][1] = -(a00 * a21 - a01 * a20) * id;
    inv.m[2][2] = (a00 * a11 - a01 * a10) * id;
    float tx = a.m[0][3], ty = a.m[1][3], tz = a.m[2][3];
    inv.m[0][3] = -(inv.m[0][0] * tx + inv.m[0][1] * ty + inv.m[0][2] * tz);
    inv.m[1][3] = -(inv.m[1][0] * tx + inv.m[1][1] * ty + inv.m[1][2] * tz);
    inv.m[2][3] = -(inv.m[2][0] * tx + inv.m[2][1] * ty + inv.m[2][2] * tz);
    return inv;
}

Vec3 XformPt(const Mat4& M, Vec3 p) {
    return {
        M.m[0][0] * p.x + M.m[0][1] * p.y + M.m[0][2] * p.z + M.m[0][3],
        M.m[1][0] * p.x + M.m[1][1] * p.y + M.m[1][2] * p.z + M.m[1][3],
        M.m[2][0] * p.x + M.m[2][1] * p.y + M.m[2][2] * p.z + M.m[2][3],
    };
}

Vec3 XformDir(const Mat4& M, Vec3 v) {
    return Normalize({
        M.m[0][0] * v.x + M.m[0][1] * v.y + M.m[0][2] * v.z,
        M.m[1][0] * v.x + M.m[1][1] * v.y + M.m[1][2] * v.z,
        M.m[2][0] * v.x + M.m[2][1] * v.y + M.m[2][2] * v.z,
    });
}

// ------------------------------------------------------------ Imported Mesh IR

struct ImpVertex {
    Vec3 pos;
    Vec3 nrm;
    Vec2 uv;
    uint32_t bone_a = 0;      // Primary bone JObj (assigned during auto/manual rig)
    uint32_t bone_b = 0;      // Optional secondary bone JObj for smooth 2-bone joint blending
    uint8_t weight_q = 4;     // 4 = 100% bone_a, 3 = 75/25, 2 = 50/50
    int16_t src_joint_a = -1; // Manual GLB primary joint index (into ImpModel::joints)
    int16_t src_joint_b = -1; // Manual GLB secondary joint index
    float src_weight_b = 0.0f;
};

struct ImpJoint {
    std::string name;
    Vec3 pos{};
};

struct ImpTri {
    uint32_t i0 = 0, i1 = 0, i2 = 0;
    int mat_idx = 0;
};

struct ImpMaterial {
    std::array<uint8_t, 4> base_color = {215, 215, 220, 255};
    std::vector<uint8_t> encoded_tex;  // Raw PNG/JPEG/WEBP bytes if embedded
    int tex_w = 0, tex_h = 0;
    std::vector<uint8_t> dxt1;         // Encoded DXT1 blocks
};

struct ImpModel {
    std::vector<ImpVertex> verts;
    std::vector<ImpTri> tris;
    std::vector<ImpMaterial> mats;
    std::vector<ImpJoint> joints;      // Populated when GLB contains glTF skins/JOINTS_0/WEIGHTS_0
    bool has_manual_skin = false;
};

// ------------------------------------------------------------ Tiny JSON Parser (for glTF 2.0)

struct JVal {
    enum Type { Null, Bool, Num, Str, Arr, Obj } type = Null;
    double num = 0;
    bool b = false;
    std::string str;
    std::vector<JVal> arr;
    std::map<std::string, JVal> obj;

    const JVal* get(const std::string& k) const {
        if (type != Obj) return nullptr;
        auto it = obj.find(k);
        return it == obj.end() ? nullptr : &it->second;
    }
    int as_int(int def = 0) const { return type == Num ? int(num) : def; }
    float as_float(float def = 0.0f) const { return type == Num ? float(num) : def; }
};

struct JParser {
    const char* s = nullptr;
    size_t len = 0, pos = 0;

    void skip() {
        while (pos < len && (unsigned char)s[pos] <= ' ') ++pos;
    }
    bool parse_str(std::string& out) {
        if (pos >= len || s[pos] != '"') return false;
        ++pos;
        out.clear();
        while (pos < len) {
            char c = s[pos++];
            if (c == '"') return true;
            if (c == '\\' && pos < len) {
                char e = s[pos++];
                if (e == '"' || e == '\\' || e == '/') out.push_back(e);
                else if (e == 'n') out.push_back('\n');
                else if (e == 'r') out.push_back('\r');
                else if (e == 't') out.push_back('\t');
                else if (e == 'u' && pos + 4 <= len) { pos += 4; out.push_back('?'); }
            } else {
                out.push_back(c);
            }
        }
        return false;
    }
    bool parse(JVal& out, int depth = 0) {
        if (depth > 64) return false;
        skip();
        if (pos >= len) return false;
        char c = s[pos];
        if (c == '{') {
            ++pos;
            out.type = JVal::Obj;
            skip();
            if (pos < len && s[pos] == '}') { ++pos; return true; }
            while (pos < len) {
                skip();
                std::string k;
                if (!parse_str(k)) return false;
                skip();
                if (pos >= len || s[pos++] != ':') return false;
                JVal v;
                if (!parse(v, depth + 1)) return false;
                out.obj[std::move(k)] = std::move(v);
                skip();
                if (pos < len && s[pos] == ',') { ++pos; continue; }
                if (pos < len && s[pos] == '}') { ++pos; return true; }
                return false;
            }
            return false;
        }
        if (c == '[') {
            ++pos;
            out.type = JVal::Arr;
            skip();
            if (pos < len && s[pos] == ']') { ++pos; return true; }
            while (pos < len) {
                JVal v;
                if (!parse(v, depth + 1)) return false;
                out.arr.push_back(std::move(v));
                skip();
                if (pos < len && s[pos] == ',') { ++pos; continue; }
                if (pos < len && s[pos] == ']') { ++pos; return true; }
                return false;
            }
            return false;
        }
        if (c == '"') {
            out.type = JVal::Str;
            return parse_str(out.str);
        }
        if (c == 't' && pos + 4 <= len && std::memcmp(s + pos, "true", 4) == 0) {
            out.type = JVal::Bool; out.b = true; pos += 4; return true;
        }
        if (c == 'f' && pos + 5 <= len && std::memcmp(s + pos, "false", 5) == 0) {
            out.type = JVal::Bool; out.b = false; pos += 5; return true;
        }
        if (c == 'n' && pos + 4 <= len && std::memcmp(s + pos, "null", 4) == 0) {
            out.type = JVal::Null; pos += 4; return true;
        }
        // Number
        char* endp = nullptr;
        out.num = std::strtod(s + pos, &endp);
        if (endp == s + pos) return false;
        out.type = JVal::Num;
        pos = size_t(endp - s);
        return true;
    }
};

// ------------------------------------------------------------ GLB (glTF 2.0) Loader

bool LoadGlb(const std::vector<uint8_t>& raw, ImpModel& out, std::string& err) {
    if (raw.size() < 20) { err = "GLB file too small"; return false; }
    uint32_t magic, ver, total_len;
    std::memcpy(&magic, raw.data(), 4);
    std::memcpy(&ver, raw.data() + 4, 4);
    std::memcpy(&total_len, raw.data() + 8, 4);
    if (magic != 0x46546C67u || ver != 2u) { err = "Not a valid glTF 2.0 GLB file"; return false; }

    const char* json_ptr = nullptr;
    size_t json_len = 0;
    const uint8_t* bin_ptr = nullptr;
    size_t bin_len = 0;

    size_t off = 12;
    while (off + 8 <= raw.size()) {
        uint32_t clen, ctype;
        std::memcpy(&clen, raw.data() + off, 4);
        std::memcpy(&ctype, raw.data() + off + 4, 4);
        off += 8;
        if (off + clen > raw.size()) break;
        if (ctype == 0x4E4F534Au && !json_ptr) { json_ptr = reinterpret_cast<const char*>(raw.data() + off); json_len = clen; }
        else if (ctype == 0x004E4942u && !bin_ptr) { bin_ptr = raw.data() + off; bin_len = clen; }
        off += clen;
    }
    if (!json_ptr || !bin_ptr) { err = "GLB missing JSON or BIN chunk"; return false; }

    JVal root;
    JParser jp{json_ptr, json_len, 0};
    if (!jp.parse(root) || root.type != JVal::Obj) { err = "Failed to parse GLB JSON"; return false; }

    const JVal* bviews = root.get("bufferViews");
    const JVal* accs = root.get("accessors");
    const JVal* meshes = root.get("meshes");
    if (!bviews || !accs || !meshes || meshes->arr.empty()) { err = "GLB contains no meshes"; return false; }

    auto get_bv = [&](int bv_idx, const uint8_t*& ptr, size_t& byte_len, size_t& byte_stride) -> bool {
        if (bv_idx < 0 || size_t(bv_idx) >= bviews->arr.size()) return false;
        const JVal& bv = bviews->arr[size_t(bv_idx)];
        size_t boff = size_t(bv.get("byteOffset") ? bv.get("byteOffset")->as_int(0) : 0);
        byte_len = size_t(bv.get("byteLength") ? bv.get("byteLength")->as_int(0) : 0);
        byte_stride = size_t(bv.get("byteStride") ? bv.get("byteStride")->as_int(0) : 0);
        if (boff + byte_len > bin_len) return false;
        ptr = bin_ptr + boff;
        return true;
    };

    auto comp_size = [](int ctype) -> size_t {
        switch (ctype) {
            case 5120: case 5121: return 1;
            case 5122: case 5123: return 2;
            case 5125: case 5126: return 4;
            default: return 0;
        }
    };
    auto type_elems = [](const std::string& t) -> size_t {
        if (t == "SCALAR") return 1;
        if (t == "VEC2") return 2;
        if (t == "VEC3") return 3;
        if (t == "VEC4") return 4;
        return 0;
    };
    auto read_float = [](const uint8_t* p, int ctype, bool norm) -> float {
        if (ctype == 5126) { float f; std::memcpy(&f, p, 4); return f; }
        if (ctype == 5121) return norm ? (float(p[0]) / 255.0f) : float(p[0]);
        if (ctype == 5120) { int8_t v = int8_t(p[0]); return norm ? std::max(-1.0f, float(v) / 127.0f) : float(v); }
        if (ctype == 5123) { uint16_t v; std::memcpy(&v, p, 2); return norm ? (float(v) / 65535.0f) : float(v); }
        if (ctype == 5122) { int16_t v; std::memcpy(&v, p, 2); return norm ? std::max(-1.0f, float(v) / 32767.0f) : float(v); }
        if (ctype == 5125) { uint32_t v; std::memcpy(&v, p, 4); return float(v); }
        return 0.0f;
    };
    auto read_u32 = [](const uint8_t* p, int ctype) -> uint32_t {
        if (ctype == 5121) return p[0];
        if (ctype == 5123) { uint16_t v; std::memcpy(&v, p, 2); return v; }
        if (ctype == 5125) { uint32_t v; std::memcpy(&v, p, 4); return v; }
        return 0;
    };

    auto read_accessor_floats = [&](int acc_idx, size_t want_elems, std::vector<float>& dst) -> bool {
        if (acc_idx < 0 || size_t(acc_idx) >= accs->arr.size()) return false;
        const JVal& ac = accs->arr[size_t(acc_idx)];
        int bv_idx = ac.get("bufferView") ? ac.get("bufferView")->as_int(-1) : -1;
        int ctype = ac.get("componentType") ? ac.get("componentType")->as_int(0) : 0;
        size_t count = size_t(ac.get("count") ? ac.get("count")->as_int(0) : 0);
        size_t aoff = size_t(ac.get("byteOffset") ? ac.get("byteOffset")->as_int(0) : 0);
        bool norm = ac.get("normalized") && ac.get("normalized")->type == JVal::Bool && ac.get("normalized")->b;
        std::string ts = ac.get("type") ? ac.get("type")->str : "";
        size_t ne = type_elems(ts);
        size_t cs = comp_size(ctype);
        if (!ne || !cs || count == 0) return false;
        const uint8_t* ptr = nullptr;
        size_t blen = 0, stride = 0;
        if (!get_bv(bv_idx, ptr, blen, stride)) return false;
        if (stride == 0) stride = ne * cs;
        if (aoff + (count - 1) * stride + ne * cs > blen) return false;
        dst.assign(count * want_elems, 0.0f);
        size_t copy_n = std::min(ne, want_elems);
        for (size_t i = 0; i < count; ++i) {
            const uint8_t* ep = ptr + aoff + i * stride;
            for (size_t k = 0; k < copy_n; ++k) dst[i * want_elems + k] = read_float(ep + k * cs, ctype, norm);
        }
        return true;
    };

    auto read_accessor_indices = [&](int acc_idx, std::vector<uint32_t>& dst) -> bool {
        if (acc_idx < 0 || size_t(acc_idx) >= accs->arr.size()) return false;
        const JVal& ac = accs->arr[size_t(acc_idx)];
        int bv_idx = ac.get("bufferView") ? ac.get("bufferView")->as_int(-1) : -1;
        int ctype = ac.get("componentType") ? ac.get("componentType")->as_int(0) : 0;
        size_t count = size_t(ac.get("count") ? ac.get("count")->as_int(0) : 0);
        size_t aoff = size_t(ac.get("byteOffset") ? ac.get("byteOffset")->as_int(0) : 0);
        size_t cs = comp_size(ctype);
        if (!cs || count == 0) return false;
        const uint8_t* ptr = nullptr;
        size_t blen = 0, stride = 0;
        if (!get_bv(bv_idx, ptr, blen, stride)) return false;
        if (stride == 0) stride = cs;
        if (aoff + (count - 1) * stride + cs > blen) return false;
        dst.resize(count);
        for (size_t i = 0; i < count; ++i) dst[i] = read_u32(ptr + aoff + i * stride, ctype);
        return true;
    };

    // Parse materials & embedded textures
    const JVal* jmats = root.get("materials");
    const JVal* jtexs = root.get("textures");
    const JVal* jimgs = root.get("images");
    if (jmats && !jmats->arr.empty()) {
        out.mats.resize(jmats->arr.size());
        for (size_t mi = 0; mi < jmats->arr.size(); ++mi) {
            const JVal& m = jmats->arr[mi];
            const JVal* pbr = m.get("pbrMetallicRoughness");
            if (pbr) {
                if (const JVal* bcf = pbr->get("baseColorFactor"); bcf && bcf->arr.size() >= 3) {
                    for (int k = 0; k < 3; ++k)
                        out.mats[mi].base_color[k] = uint8_t(std::clamp(bcf->arr[k].as_float(1.0f), 0.0f, 1.0f) * 255.0f);
                }
                if (const JVal* bct = pbr->get("baseColorTexture"); bct && bct->get("index")) {
                    int ti = bct->get("index")->as_int(-1);
                    if (jtexs && ti >= 0 && size_t(ti) < jtexs->arr.size()) {
                        int src = jtexs->arr[size_t(ti)].get("source") ? jtexs->arr[size_t(ti)].get("source")->as_int(-1) : -1;
                        if (jimgs && src >= 0 && size_t(src) < jimgs->arr.size()) {
                            int ibv = jimgs->arr[size_t(src)].get("bufferView") ? jimgs->arr[size_t(src)].get("bufferView")->as_int(-1) : -1;
                            const uint8_t* ip = nullptr;
                            size_t ilen = 0, istride = 0;
                            if (get_bv(ibv, ip, ilen, istride) && ilen > 0) {
                                out.mats[mi].encoded_tex.assign(ip, ip + ilen);
                            }
                        }
                    }
                }
            }
        }
    }
    if (out.mats.empty()) out.mats.push_back(ImpMaterial{});

    auto read_accessor_u32_vec = [&](int acc_idx, size_t want_elems, std::vector<uint32_t>& dst) -> bool {
        if (acc_idx < 0 || size_t(acc_idx) >= accs->arr.size()) return false;
        const JVal& ac = accs->arr[size_t(acc_idx)];
        int bv_idx = ac.get("bufferView") ? ac.get("bufferView")->as_int(-1) : -1;
        int ctype = ac.get("componentType") ? ac.get("componentType")->as_int(0) : 0;
        size_t count = size_t(ac.get("count") ? ac.get("count")->as_int(0) : 0);
        size_t aoff = size_t(ac.get("byteOffset") ? ac.get("byteOffset")->as_int(0) : 0);
        std::string tstr = ac.get("type") ? ac.get("type")->str : "";
        size_t ne = type_elems(tstr);
        size_t cs = comp_size(ctype);
        if (!ne || !cs || count == 0) return false;
        const uint8_t* ptr = nullptr;
        size_t blen = 0, stride = 0;
        if (!get_bv(bv_idx, ptr, blen, stride)) return false;
        if (stride == 0) stride = ne * cs;
        if (aoff + (count - 1) * stride + ne * cs > blen) return false;
        dst.assign(count * want_elems, 0u);
        size_t copy_n = std::min(ne, want_elems);
        for (size_t i = 0; i < count; ++i) {
            const uint8_t* ep = ptr + aoff + i * stride;
            for (size_t k = 0; k < copy_n; ++k) dst[i * want_elems + k] = read_u32(ep + k * cs, ctype);
        }
        return true;
    };

    // Precompute node world transforms & names so glTF skins (Manual Rig) can resolve exact joint positions
    const JVal* nodes = root.get("nodes");
    std::vector<Mat4> node_world;
    std::vector<std::string> node_name;
    if (nodes && !nodes->arr.empty()) {
        size_t nn = nodes->arr.size();
        node_world.resize(nn);
        node_name.resize(nn);
        std::vector<bool> has_parent(nn, false);
        for (size_t i = 0; i < nn; ++i) {
            const JVal& nd = nodes->arr[i];
            if (const JVal* jn = nd.get("name")) node_name[i] = jn->str;
            if (const JVal* ch = nd.get("children")) {
                for (const JVal& ci : ch->arr) {
                    int id = ci.as_int(-1);
                    if (id >= 0 && size_t(id) < nn) has_parent[size_t(id)] = true;
                }
            }
        }
        std::vector<bool> visited(nn, false);
        auto walk_tr = [&](auto&& self, int ni, const Mat4& parent_m) -> void {
            if (ni < 0 || size_t(ni) >= nn || visited[size_t(ni)]) return;
            visited[size_t(ni)] = true;
            const JVal& nd = nodes->arr[size_t(ni)];
            Mat4 local_m{};
            if (const JVal* jm = nd.get("matrix"); jm && jm->arr.size() == 16) {
                for (int col = 0; col < 4; ++col)
                    for (int row = 0; row < 4; ++row)
                        local_m.m[row][col] = jm->arr[size_t(col * 4 + row)].as_float(row == col ? 1.0f : 0.0f);
            } else {
                Vec3 t{0, 0, 0}, s{1, 1, 1};
                float qx = 0, qy = 0, qz = 0, qw = 1;
                if (const JVal* jt = nd.get("translation"); jt && jt->arr.size() >= 3)
                    t = {jt->arr[0].as_float(0), jt->arr[1].as_float(0), jt->arr[2].as_float(0)};
                if (const JVal* js = nd.get("scale"); js && js->arr.size() >= 3)
                    s = {js->arr[0].as_float(1), js->arr[1].as_float(1), js->arr[2].as_float(1)};
                if (const JVal* jr = nd.get("rotation"); jr && jr->arr.size() >= 4) {
                    qx = jr->arr[0].as_float(0); qy = jr->arr[1].as_float(0);
                    qz = jr->arr[2].as_float(0); qw = jr->arr[3].as_float(1);
                }
                local_m = MakeTrsQuat(t, qx, qy, qz, qw, s);
            }
            Mat4 wm = Mul(parent_m, local_m);
            node_world[size_t(ni)] = wm;
            if (const JVal* ch = nd.get("children")) {
                for (const JVal& ci : ch->arr) self(self, ci.as_int(-1), wm);
            }
        };
        for (size_t i = 0; i < nn; ++i) {
            if (!has_parent[i]) walk_tr(walk_tr, int(i), Mat4{});
        }
    }

    // Parse glTF skins (joint lists + bind-pose world positions via inverseBindMatrices or node world matrices)
    std::vector<std::vector<int16_t>> skin_joint_map;
    if (const JVal* jskins = root.get("skins"); jskins && !jskins->arr.empty()) {
        skin_joint_map.resize(jskins->arr.size());
        for (size_t si = 0; si < jskins->arr.size(); ++si) {
            const JVal& sk = jskins->arr[si];
            const JVal* jarr = sk.get("joints");
            if (!jarr || jarr->arr.empty()) continue;
            std::vector<float> ibms;
            bool has_ibm = sk.get("inverseBindMatrices") &&
                           read_accessor_floats(sk.get("inverseBindMatrices")->as_int(-1), 16, ibms);
            skin_joint_map[si].resize(jarr->arr.size(), -1);
            for (size_t ji = 0; ji < jarr->arr.size(); ++ji) {
                int nid = jarr->arr[ji].as_int(-1);
                ImpJoint jnt{};
                if (nid >= 0 && size_t(nid) < node_name.size()) jnt.name = node_name[size_t(nid)];
                if (has_ibm && (ji + 1) * 16 <= ibms.size()) {
                    Mat4 ibm{};
                    for (int col = 0; col < 4; ++col)
                        for (int row = 0; row < 4; ++row)
                            ibm.m[row][col] = ibms[ji * 16 + size_t(col * 4 + row)];
                    Mat4 bind_w = InvertAffine(ibm);
                    jnt.pos = {bind_w.m[0][3], bind_w.m[1][3], bind_w.m[2][3]};
                } else if (nid >= 0 && size_t(nid) < node_world.size()) {
                    const Mat4& wm = node_world[size_t(nid)];
                    jnt.pos = {wm.m[0][3], wm.m[1][3], wm.m[2][3]};
                }
                int16_t gid = int16_t(out.joints.size());
                out.joints.push_back(std::move(jnt));
                skin_joint_map[si][ji] = gid;
            }
        }
    }

    // Helper to append a mesh transformed by a world matrix (and capture optional JOINTS_0 / WEIGHTS_0)
    auto append_mesh = [&](int mesh_idx, int skin_idx, const Mat4& world_m) {
        if (mesh_idx < 0 || size_t(mesh_idx) >= meshes->arr.size()) return;
        const JVal& mesh = meshes->arr[size_t(mesh_idx)];
        const JVal* prims = mesh.get("primitives");
        if (!prims) return;
        const std::vector<int16_t>* smap =
            (skin_idx >= 0 && size_t(skin_idx) < skin_joint_map.size())
                ? &skin_joint_map[size_t(skin_idx)]
                : (!skin_joint_map.empty() ? &skin_joint_map[0] : nullptr);
        for (const JVal& pr : prims->arr) {
            int mode = pr.get("mode") ? pr.get("mode")->as_int(4) : 4;
            if (mode != 4) continue;  // TRIANGLES only
            const JVal* attrs = pr.get("attributes");
            if (!attrs || !attrs->get("POSITION")) continue;
            std::vector<float> pos_f, nrm_f, uv_f, wt_f;
            std::vector<uint32_t> jnt_u;
            if (!read_accessor_floats(attrs->get("POSITION")->as_int(-1), 3, pos_f)) continue;
            bool has_nrm = attrs->get("NORMAL") && read_accessor_floats(attrs->get("NORMAL")->as_int(-1), 3, nrm_f);
            bool has_uv = attrs->get("TEXCOORD_0") && read_accessor_floats(attrs->get("TEXCOORD_0")->as_int(-1), 2, uv_f);
            bool has_skin_v = smap && !smap->empty() &&
                              attrs->get("JOINTS_0") && attrs->get("WEIGHTS_0") &&
                              read_accessor_u32_vec(attrs->get("JOINTS_0")->as_int(-1), 4, jnt_u) &&
                              read_accessor_floats(attrs->get("WEIGHTS_0")->as_int(-1), 4, wt_f);
            size_t vcnt = pos_f.size() / 3;
            std::vector<uint32_t> idx;
            if (pr.get("indices")) {
                if (!read_accessor_indices(pr.get("indices")->as_int(-1), idx)) continue;
            } else {
                idx.resize(vcnt);
                for (size_t i = 0; i < vcnt; ++i) idx[i] = uint32_t(i);
            }
            int mat_i = pr.get("material") ? pr.get("material")->as_int(0) : 0;
            if (mat_i < 0 || size_t(mat_i) >= out.mats.size()) mat_i = 0;

            // For skinned glTF meshes, vertex positions in BIND pose are already in armature/world space if
            // inverseBindMatrices were baked in world space; apply node world_m when unskinned.
            const Mat4& mesh_m = has_skin_v ? Mat4{} : world_m;
            if (has_skin_v) out.has_manual_skin = true;

            uint32_t base_v = uint32_t(out.verts.size());
            out.verts.resize(base_v + vcnt);
            for (size_t i = 0; i < vcnt; ++i) {
                Vec3 p{pos_f[i * 3], pos_f[i * 3 + 1], pos_f[i * 3 + 2]};
                Vec3 n = has_nrm ? Vec3{nrm_f[i * 3], nrm_f[i * 3 + 1], nrm_f[i * 3 + 2]} : Vec3{0, 1, 0};
                Vec2 uv = has_uv ? Vec2{uv_f[i * 2], uv_f[i * 2 + 1]} : Vec2{0.5f, 0.5f};
                ImpVertex iv{XformPt(mesh_m, p), XformDir(mesh_m, n), uv, 0, 0, 4, -1, -1, 0.0f};
                if (has_skin_v && (i + 1) * 4 <= jnt_u.size() && (i + 1) * 4 <= wt_f.size()) {
                    float best_wa = -1.0f, best_wb = -1.0f;
                    int16_t best_ja = -1, best_jb = -1;
                    for (size_t k = 0; k < 4; ++k) {
                        uint32_t lj = jnt_u[i * 4 + k];
                        float w = wt_f[i * 4 + k];
                        if (w <= 1e-4f || lj >= smap->size()) continue;
                        int16_t gj = (*smap)[lj];
                        if (gj < 0) continue;
                        if (gj == best_ja) { best_wa += w; continue; }
                        if (gj == best_jb) { best_wb += w; if (best_wb > best_wa) { std::swap(best_wa, best_wb); std::swap(best_ja, best_jb); } continue; }
                        if (w > best_wa) { best_wb = best_wa; best_jb = best_ja; best_wa = w; best_ja = gj; }
                        else if (w > best_wb) { best_wb = w; best_jb = gj; }
                    }
                    if (best_ja >= 0) {
                        iv.src_joint_a = best_ja;
                        if (best_jb >= 0 && best_wb > 0.0f && (best_wa + best_wb) > 1e-5f) {
                            iv.src_joint_b = best_jb;
                            iv.src_weight_b = best_wb / (best_wa + best_wb);
                        }
                    }
                }
                out.verts[base_v + i] = iv;
            }
            for (size_t k = 0; k + 2 < idx.size(); k += 3) {
                uint32_t a = idx[k], b = idx[k + 1], c = idx[k + 2];
                if (a >= vcnt || b >= vcnt || c >= vcnt || a == b || b == c || a == c) continue;
                out.tris.push_back({base_v + a, base_v + b, base_v + c, mat_i});
            }
        }
    };

    if (nodes && !nodes->arr.empty()) {
        for (size_t i = 0; i < nodes->arr.size(); ++i) {
            const JVal& nd = nodes->arr[i];
            if (const JVal* jm = nd.get("mesh")) {
                int sk_i = nd.get("skin") ? nd.get("skin")->as_int(-1) : -1;
                append_mesh(jm->as_int(-1), sk_i, node_world[i]);
            }
        }
    } else {
        for (size_t i = 0; i < meshes->arr.size(); ++i) append_mesh(int(i), -1, Mat4{});
    }

    if (out.verts.empty() || out.tris.empty()) { err = "GLB contains no valid triangles"; return false; }
    return true;
}

// ------------------------------------------------------------ OBJ Loader

bool LoadObj(const std::vector<uint8_t>& raw, ImpModel& out, std::string& err) {
    std::string text(reinterpret_cast<const char*>(raw.data()), raw.size());
    std::istringstream ss(text);
    std::vector<Vec3> pos, nrm;
    std::vector<Vec2> uvs;
    std::unordered_map<std::string, int> mat_map;
    out.mats.push_back(ImpMaterial{});
    int cur_mat = 0;

    std::string line;
    while (std::getline(ss, line)) {
        if (line.empty() || line[0] == '#') continue;
        std::istringstream ls(line);
        std::string tok;
        ls >> tok;
        if (tok == "v") {
            Vec3 p;
            if (ls >> p.x >> p.y >> p.z) pos.push_back(p);
        } else if (tok == "vn") {
            Vec3 n;
            if (ls >> n.x >> n.y >> n.z) nrm.push_back(Normalize(n));
        } else if (tok == "vt") {
            Vec2 t;
            if (ls >> t.x >> t.y) uvs.push_back({t.x, 1.0f - t.y});  // Flip OBJ bottom-left V -> D3D top-left V
        } else if (tok == "usemtl") {
            std::string mn;
            if (ls >> mn) {
                auto it = mat_map.find(mn);
                if (it == mat_map.end()) {
                    cur_mat = int(out.mats.size());
                    mat_map[mn] = cur_mat;
                    out.mats.push_back(ImpMaterial{});
                } else cur_mat = it->second;
            }
        } else if (tok == "f") {
            std::vector<uint32_t> poly;
            std::string vtok;
            while (ls >> vtok) {
                int vi = 0, ti = 0, ni = 0;
                const char* p = vtok.c_str();
                vi = int(std::strtol(p, const_cast<char**>(&p), 10));
                if (*p == '/') {
                    ++p;
                    if (*p != '/') ti = int(std::strtol(p, const_cast<char**>(&p), 10));
                    if (*p == '/') {
                        ++p;
                        ni = int(std::strtol(p, const_cast<char**>(&p), 10));
                    }
                }
                int pidx = vi > 0 ? vi - 1 : int(pos.size()) + vi;
                int tidx = ti > 0 ? ti - 1 : (ti < 0 ? int(uvs.size()) + ti : -1);
                int nidx = ni > 0 ? ni - 1 : (ni < 0 ? int(nrm.size()) + ni : -1);
                if (pidx < 0 || size_t(pidx) >= pos.size()) continue;
                ImpVertex iv{};
                iv.pos = pos[size_t(pidx)];
                iv.uv = (tidx >= 0 && size_t(tidx) < uvs.size()) ? uvs[size_t(tidx)] : Vec2{0.5f, 0.5f};
                iv.nrm = (nidx >= 0 && size_t(nidx) < nrm.size()) ? nrm[size_t(nidx)] : Vec3{0, 0, 0};
                poly.push_back(uint32_t(out.verts.size()));
                out.verts.push_back(iv);
            }
            for (size_t k = 1; k + 1 < poly.size(); ++k) {
                out.tris.push_back({poly[0], poly[k], poly[k + 1], cur_mat});
            }
        }
    }
    if (out.verts.empty() || out.tris.empty()) { err = "OBJ contains no valid geometry"; return false; }

    // Fill missing normals from face normals
    for (const auto& t : out.tris) {
        Vec3 fn = Cross(out.verts[t.i1].pos - out.verts[t.i0].pos, out.verts[t.i2].pos - out.verts[t.i0].pos);
        auto add_if_zero = [&](uint32_t id) {
            auto& n = out.verts[id].nrm;
            if (n.x * n.x + n.y * n.y + n.z * n.z < 1e-4f) n = Normalize(fn);
        };
        add_if_zero(t.i0); add_if_zero(t.i1); add_if_zero(t.i2);
    }
    return true;
}

// ------------------------------------------------------------ Spatial Grid Auto-Decimation

void DecimateIfTooHeavy(ImpModel& model) {
    if (model.tris.size() <= kMaxTriangles) return;
    Vec3 lo{1e9f, 1e9f, 1e9f}, hi{-1e9f, -1e9f, -1e9f};
    for (const auto& v : model.verts) {
        lo.x = std::min(lo.x, v.pos.x); lo.y = std::min(lo.y, v.pos.y); lo.z = std::min(lo.z, v.pos.z);
        hi.x = std::max(hi.x, v.pos.x); hi.y = std::max(hi.y, v.pos.y); hi.z = std::max(hi.z, v.pos.z);
    }
    float span = std::max({hi.x - lo.x, hi.y - lo.y, hi.z - lo.z, 1e-4f});
    float raw_h = std::max(hi.y - lo.y, 1e-4f);
    bool z_is_lat = (hi.z - lo.z) > (hi.x - lo.x) * 1.45f;
    float lat_mid = z_is_lat ? 0.5f * (lo.z + hi.z) : 0.5f * (lo.x + hi.x);
    float dep_mid = z_is_lat ? 0.5f * (lo.x + hi.x) : 0.5f * (lo.z + hi.z);
    float leg_split_y = lo.y + 0.48f * raw_h;
    auto leg_side_bit = [&](const Vec3& p) -> int32_t {
        if (p.y >= leg_split_y) return 0;
        float lat = z_is_lat ? p.z : p.x;
        return (lat >= lat_mid) ? 1 : -1;
    };
    // Smooth, strictly monotonic HD coordinate warp used ONLY for cell keys (original vertex positions untouched!):
    // Allocates ~4.5x higher polygon density to the Head/Face (ry > 0.78) and ~3.2x higher density to Forearms/Hands
    // so faces, eyes, lips, and hands stay razor-sharp & HD while keeping total triangle count fast at 60 FPS!
    auto smoothstep01 = [](float e0, float e1, float x) -> float {
        float t = std::clamp((x - e0) / std::max(e1 - e0, 1e-5f), 0.0f, 1.0f);
        return t * t * (3.0f - 2.0f * t);
    };
    auto hd_warp = [&](const Vec3& p) -> Vec3 {
        float ry = (p.y - lo.y) / raw_h;
        // Balanced HD warp: ~2.9x higher surface density on Head/Face and ~2.6x on Forearms/Hands
        // while keeping Torso/Legs/Dress super smooth across 20,000 triangles!
        float wy = (ry <= 0.78f) ? (p.y - lo.y) : (0.78f * raw_h + (ry - 0.78f) * raw_h * 1.75f);
        float lat = (z_is_lat ? p.z : p.x) - lat_mid;
        float dep = (z_is_lat ? p.x : p.z) - dep_mid;
        float head_boost = 1.0f + 0.65f * smoothstep01(0.76f, 0.84f, ry);
        float abs_lat = std::fabs(lat);
        float hand_lat = (abs_lat <= 0.22f * raw_h)
                             ? lat
                             : ((lat >= 0.0f ? 1.0f : -1.0f) * (0.22f * raw_h + (abs_lat - 0.22f * raw_h) * 1.65f));
        float hand_boost = 1.0f + 0.55f * smoothstep01(0.22f * raw_h, 0.30f * raw_h, abs_lat) *
                                      smoothstep01(0.42f, 0.55f, ry);
        float wlat = hand_lat * head_boost;
        float wdep = dep * std::max(head_boost, hand_boost);
        return z_is_lat ? Vec3{wdep, wy, wlat} : Vec3{wlat, wy, wdep};
    };

    struct PosKey {
        int32_t x, y, z, s;
        bool operator==(const PosKey& o) const { return x == o.x && y == o.y && z == o.z && s == o.s; }
    };
    struct PosKeyHash {
        size_t operator()(const PosKey& k) const {
            uint64_t h = uint64_t(uint32_t(k.x)) * 73856093ull ^
                         uint64_t(uint32_t(k.y)) * 19349663ull ^
                         uint64_t(uint32_t(k.z)) * 83492791ull ^
                         uint64_t(uint32_t(k.s)) * 2654435761ull;
            return size_t(h ^ (h >> 32));
        }
    };
    struct Key {
        int32_t x, y, z, s, m, uq, vq;
        bool operator==(const Key& o) const {
            return x == o.x && y == o.y && z == o.z && s == o.s && m == o.m && uq == o.uq && vq == o.vq;
        }
    };
    struct KeyHash {
        size_t operator()(const Key& k) const {
            uint64_t h = uint64_t(uint32_t(k.x)) * 73856093ull ^
                         uint64_t(uint32_t(k.y)) * 19349663ull ^
                         uint64_t(uint32_t(k.z)) * 83492791ull ^
                         uint64_t(uint32_t(k.s)) * 97531ull ^
                         uint64_t(uint32_t(k.m)) * 2654435761ull ^
                         uint64_t(uint32_t(k.uq)) * 40503ull ^
                         uint64_t(uint32_t(k.vq)) * 12289ull;
            return size_t(h ^ (h >> 32));
        }
    };

    // Single-pass UV-seam-aware adaptive HD clustering directly from the original untouched high-res mesh:
    // - Separate UV atlas islands NEVER merge UVs (zero zebra seam streaks)
    // - Lower-body left/right leg side bit prevents close inner thighs from accidentally welding together
    // - Adaptive HD warp concentrates high detail on face/eyes/lips and hands/fingers
    // - Shared welded 3D position AND shared smooth normal per (x,y,z,s) cell (watertight + silky smooth shading!)
    auto run_cluster = [&](float grid_n, std::vector<ImpVertex>& out_v, std::vector<ImpTri>& out_t) {
        float inv_cell = grid_n / span;
        struct PosAccum { Vec3 pos_sum{}; Vec3 nrm_sum{}; uint32_t cnt = 0; };
        std::unordered_map<PosKey, PosAccum, PosKeyHash> pos_cells;
        pos_cells.reserve(std::min<size_t>(model.verts.size(), 65536));
        for (const auto& v : model.verts) {
            Vec3 wp = hd_warp(v.pos);
            PosKey pk{
                int32_t(std::floor(wp.x * inv_cell)),
                int32_t(std::floor(wp.y * inv_cell)),
                int32_t(std::floor(wp.z * inv_cell)),
                leg_side_bit(v.pos),
            };
            auto& acc = pos_cells[pk];
            acc.pos_sum = acc.pos_sum + v.pos;
            acc.nrm_sum = acc.nrm_sum + v.nrm;
            acc.cnt++;
        }

        std::unordered_map<Key, uint32_t, KeyHash> cell_to_v;
        cell_to_v.reserve(pos_cells.size() * 2);
        out_v.clear();
        out_t.clear();
        std::vector<uint32_t> counts;
        std::vector<PosKey> vert_pkeys;
        out_t.reserve(std::min<size_t>(model.tris.size(), 65536));

        auto map_v = [&](uint32_t old_i, int mat_i) -> uint32_t {
            const auto& v = model.verts[old_i];
            Vec3 wp = hd_warp(v.pos);
            int32_t cx = int32_t(std::floor(wp.x * inv_cell));
            int32_t cy = int32_t(std::floor(wp.y * inv_cell));
            int32_t cz = int32_t(std::floor(wp.z * inv_cell));
            int32_t cs = leg_side_bit(v.pos);
            // Quantize UV at 8x8 atlas buckets so interior triangles merge cleanly at high 3D resolution
            // while distinct UV islands stay 100% separated (zero seam stretching!)
            Key k{
                cx, cy, cz, cs, mat_i,
                int32_t(std::floor(v.uv.x * 8.0f)),
                int32_t(std::floor(v.uv.y * 8.0f)),
            };
            auto [it, inserted] = cell_to_v.emplace(k, uint32_t(out_v.size()));
            if (inserted) {
                out_v.push_back(v);
                counts.push_back(1);
                vert_pkeys.push_back({cx, cy, cz, cs});
            } else {
                uint32_t ni = it->second;
                out_v[ni].uv.x += v.uv.x;
                out_v[ni].uv.y += v.uv.y;
                counts[ni]++;
            }
            return it->second;
        };

        for (const auto& t : model.tris) {
            uint32_t a = map_v(t.i0, t.mat_idx);
            uint32_t b = map_v(t.i1, t.mat_idx);
            uint32_t c = map_v(t.i2, t.mat_idx);
            if (a != b && b != c && a != c) {
                if (vert_pkeys[a] == vert_pkeys[b] || vert_pkeys[b] == vert_pkeys[c] || vert_pkeys[a] == vert_pkeys[c]) continue;
                out_t.push_back({a, b, c, t.mat_idx});
            }
        }
        for (size_t i = 0; i < out_v.size(); ++i) {
            const auto& acc = pos_cells[vert_pkeys[i]];
            out_v[i].pos = acc.pos_sum * (1.0f / float(acc.cnt));
            out_v[i].nrm = Normalize(acc.nrm_sum);
            float inv = 1.0f / float(counts[i]);
            out_v[i].uv.x *= inv;
            out_v[i].uv.y *= inv;
        }
    };

    // Binary search for the FINEST 1-pass adaptive HD grid_n whose triangle count fits <= kMaxTriangles
    float lo_g = 32.0f, hi_g = 175.0f;
    std::vector<ImpVertex> best_v, cur_v;
    std::vector<ImpTri> best_t, cur_t;
    for (int iter = 0; iter < 7; ++iter) {
        float mid = 0.5f * (lo_g + hi_g);
        run_cluster(mid, cur_v, cur_t);
        if (cur_t.size() <= kMaxTriangles && cur_t.size() >= 200) {
            best_v = std::move(cur_v);
            best_t = std::move(cur_t);
            lo_g = mid;  // Try finer grid!
        } else {
            hi_g = mid;
        }
    }
    if (best_t.empty()) run_cluster(32.0f, best_v, best_t);
    if (best_t.size() >= 200) {
        model.verts = std::move(best_v);
        model.tris = std::move(best_t);
    }
    if (model.tris.size() > kMaxTriangles) model.tris.resize(kMaxTriangles);
}

// ------------------------------------------------------------ Fast DXT1 (BC1) Encoder

uint16_t PackRgb565(uint8_t r, uint8_t g, uint8_t b) {
    return uint16_t(((r >> 3) << 11) | ((g >> 2) << 5) | (b >> 3));
}

void UnpackRgb565(uint16_t c, int& r, int& g, int& b) {
    r = ((c >> 11) & 31); r = (r << 3) | (r >> 2);
    g = ((c >> 5) & 63);  g = (g << 2) | (g >> 4);
    b = (c & 31);         b = (b << 3) | (b >> 2);
}

void EncodeDxt1(const uint8_t* rgba, int w, int h, std::vector<uint8_t>& out) {
    int bw = std::max(1, w / 4);
    int bh = std::max(1, h / 4);
    out.resize(size_t(bw) * size_t(bh) * 8u);
    uint8_t* dst = out.data();

    for (int by = 0; by < bh; ++by) {
        for (int bx = 0; bx < bw; ++bx) {
            uint8_t blk[16][3];
            int sum_r = 0, sum_g = 0, sum_b = 0;
            for (int y = 0; y < 4; ++y) {
                int py = std::min(h - 1, by * 4 + y);
                for (int x = 0; x < 4; ++x) {
                    int px = std::min(w - 1, bx * 4 + x);
                    const uint8_t* p = rgba + (size_t(py) * w + px) * 4;
                    int idx = y * 4 + x;
                    blk[idx][0] = p[0]; blk[idx][1] = p[1]; blk[idx][2] = p[2];
                    sum_r += p[0]; sum_g += p[1]; sum_b += p[2];
                }
            }
            // Principal-axis real-pixel endpoint selection: NEVER invents fake cyan/green corner colors
            // on contrasting edges (eyes, hair bangs, purple sleeves, skin tones)!
            int mr = sum_r >> 4, mg = sum_g >> 4, mb = sum_b >> 4;
            int far_i = 0, far_d = -1;
            for (int i = 0; i < 16; ++i) {
                int dr = int(blk[i][0]) - mr;
                int dg = int(blk[i][1]) - mg;
                int db = int(blk[i][2]) - mb;
                int d = dr * dr + dg * dg + db * db;
                if (d > far_d) { far_d = d; far_i = i; }
            }
            int ax_r = int(blk[far_i][0]) - mr;
            int ax_g = int(blk[far_i][1]) - mg;
            int ax_b = int(blk[far_i][2]) - mb;
            int min_i = 0, max_i = 0;
            int min_p = 1 << 30, max_p = -(1 << 30);
            for (int i = 0; i < 16; ++i) {
                int p = (int(blk[i][0]) - mr) * ax_r + (int(blk[i][1]) - mg) * ax_g + (int(blk[i][2]) - mb) * ax_b;
                if (p < min_p) { min_p = p; min_i = i; }
                if (p > max_p) { max_p = p; max_i = i; }
            }

            uint16_t c0 = PackRgb565(blk[max_i][0], blk[max_i][1], blk[max_i][2]);
            uint16_t c1 = PackRgb565(blk[min_i][0], blk[min_i][1], blk[min_i][2]);
            if (c0 < c1) std::swap(c0, c1);
            if (c0 == c1) {
                if (c0 < 0xFFFF) c0++;
                else c1--;
            }

            int pal[4][3];
            UnpackRgb565(c0, pal[0][0], pal[0][1], pal[0][2]);
            UnpackRgb565(c1, pal[1][0], pal[1][1], pal[1][2]);
            for (int k = 0; k < 3; ++k) {
                pal[2][k] = (2 * pal[0][k] + pal[1][k] + 1) / 3;
                pal[3][k] = (pal[0][k] + 2 * pal[1][k] + 1) / 3;
            }

            uint32_t bits = 0;
            for (int i = 0; i < 16; ++i) {
                int best_j = 0, best_d = 1 << 30;
                for (int j = 0; j < 4; ++j) {
                    int dr = int(blk[i][0]) - pal[j][0];
                    int dg = int(blk[i][1]) - pal[j][1];
                    int db = int(blk[i][2]) - pal[j][2];
                    int d = dr * dr + dg * dg + db * db;
                    if (d < best_d) { best_d = d; best_j = j; }
                }
                bits |= uint32_t(best_j) << (i * 2);
            }
            dst[0] = uint8_t(c0 & 0xFF);
            dst[1] = uint8_t(c0 >> 8);
            dst[2] = uint8_t(c1 & 0xFF);
            dst[3] = uint8_t(c1 >> 8);
            std::memcpy(dst + 4, &bits, 4);
            dst += 8;
        }
    }
}

void BuildSolidRgba(const std::array<uint8_t, 4>& c, int dim, std::vector<uint8_t>& rgba) {
    rgba.resize(size_t(dim) * size_t(dim) * 4u);
    for (size_t i = 0; i < rgba.size(); i += 4) {
        rgba[i] = c[0]; rgba[i + 1] = c[1]; rgba[i + 2] = c[2]; rgba[i + 3] = 255;
    }
}

// ------------------------------------------------------------ Original .dat Parsing & Reference Point Cloud

struct RefPoint {
    Vec3 pos;
    uint32_t jobj_ptr = 0;
};

struct OrigDatInfo {
    uint32_t data_sz = 0;
    uint32_t nreloc = 0;
    uint32_t nroots = 0;
    uint32_t root_jobj = 0;
    uint32_t template_vdesc = 0;
    uint32_t template_tobj = 0;
    uint32_t template_mobj_rm = 0x00000014u;
    std::vector<uint32_t> jobjs_with_dobj;
    std::unordered_map<uint32_t, uint32_t> jobj_flags;
    std::unordered_map<uint32_t, Mat4> world_mtx;
    std::unordered_map<uint32_t, Mat4> inv_world_mtx;
    std::unordered_set<uint32_t> valid_inv_mtx;  // JObjs whose stored inv_mtx matches inv_world_mtx (safe for 2-bone blend)
    std::vector<RefPoint> ref_points;
    Vec3 bbox_min{1e9f, 1e9f, 1e9f};
    Vec3 bbox_max{-1e9f, -1e9f, -1e9f};
};

uint32_t ReadU32(const std::vector<uint8_t>& d, size_t off) {
    uint32_t v = 0;
    if (off + 4 <= d.size()) std::memcpy(&v, d.data() + off, 4);
    return v;
}

float ReadF32(const std::vector<uint8_t>& d, size_t off) {
    float v = 0;
    if (off + 4 <= d.size()) std::memcpy(&v, d.data() + off, 4);
    return v;
}

bool ParseOriginalDat(const std::vector<uint8_t>& d, OrigDatInfo& info, std::string& err) {
    if (d.size() < 0x80) { err = "Original .dat too small"; return false; }
    info.data_sz = ReadU32(d, 4);
    info.nreloc = ReadU32(d, 8);
    info.nroots = ReadU32(d, 12);
    size_t reloc_off = size_t(kHsdBias) + info.data_sz;
    size_t reloc_end = reloc_off + size_t(info.nreloc) * 4u;
    if (reloc_end + 8 > d.size()) { err = "Original .dat relocation table truncated"; return false; }

    uint32_t root_off = ReadU32(d, reloc_end);
    uint32_t models_ptr = ReadU32(d, kHsdBias + root_off);
    uint32_t arr_ptr = ReadU32(d, kHsdBias + models_ptr);
    info.root_jobj = ReadU32(d, kHsdBias + arr_ptr);
    if (!info.root_jobj || kHsdBias + info.root_jobj + 0x40 > reloc_off) {
        err = "Failed to locate root JObj in original .dat";
        return false;
    }

    // 1. Walk JObj hierarchy & compute world + inverse-world matrices + verify stored inv_mtx
    std::unordered_set<uint32_t> visited;
    std::vector<uint32_t> jobj_order;
    std::unordered_map<uint32_t, uint32_t> jobj_parent;
    std::unordered_map<uint32_t, int> jobj_depth;
    std::unordered_map<uint32_t, bool> jobj_has_child;
    float max_jobj_y = 0.0f;
    auto walk_j = [&](auto&& self, uint32_t ptr, const Mat4& parent_m, uint32_t parent_ptr, int depth) -> void {
        if (!ptr || visited.count(ptr) || kHsdBias + ptr + 0x40 > reloc_off) return;
        visited.insert(ptr);
        uint32_t flags = ReadU32(d, kHsdBias + ptr + 0x04);
        uint32_t child = ReadU32(d, kHsdBias + ptr + 0x08);
        uint32_t nxt   = ReadU32(d, kHsdBias + ptr + 0x0C);
        uint32_t dobj  = ReadU32(d, kHsdBias + ptr + 0x10);
        Vec3 rot{ReadF32(d, kHsdBias + ptr + 0x14), ReadF32(d, kHsdBias + ptr + 0x18), ReadF32(d, kHsdBias + ptr + 0x1C)};
        Vec3 scl{ReadF32(d, kHsdBias + ptr + 0x20), ReadF32(d, kHsdBias + ptr + 0x24), ReadF32(d, kHsdBias + ptr + 0x28)};
        Vec3 pos{ReadF32(d, kHsdBias + ptr + 0x2C), ReadF32(d, kHsdBias + ptr + 0x30), ReadF32(d, kHsdBias + ptr + 0x34)};
        uint32_t invp  = ReadU32(d, kHsdBias + ptr + 0x38);
        Mat4 wm = Mul(parent_m, MakeTrsEuler(pos, rot, scl));
        info.jobj_flags[ptr] = flags;
        info.world_mtx[ptr] = wm;
        info.inv_world_mtx[ptr] = InvertAffine(wm);
        jobj_parent[ptr] = parent_ptr;
        jobj_depth[ptr] = depth;
        jobj_has_child[ptr] = (child != 0);
        max_jobj_y = std::max(max_jobj_y, wm.m[1][3]);
        if (invp && kHsdBias + invp + 48 <= reloc_off) {
            Mat4 stored{};
            for (int r = 0; r < 3; ++r)
                for (int c = 0; c < 4; ++c)
                    stored.m[r][c] = ReadF32(d, kHsdBias + invp + size_t(r * 4 + c) * 4u);
            Mat4 prod = Mul(wm, stored);
            float max_err = 0.0f;
            for (int r = 0; r < 3; ++r)
                for (int c = 0; c < 4; ++c)
                    max_err = std::max(max_err, std::fabs(prod.m[r][c] - (r == c ? 1.0f : 0.0f)));
            if (max_err < 0.08f) info.valid_inv_mtx.insert(ptr);
        }
        if (dobj) info.jobjs_with_dobj.push_back(ptr);
        jobj_order.push_back(ptr);
        self(self, child, wm, ptr, depth + 1);
        self(self, nxt, parent_m, parent_ptr, depth);
    };
    walk_j(walk_j, info.root_jobj, Mat4{}, 0u, 0);

    // Build clean bone collapse map so custom models don't deform on fighter-specific facial bones
    // (jaw snarl, eyeballs, mouth, hair strands under depth-9 Head bone) or individual finger phalanges (depth >= 14).
    uint32_t head_jobj = 0;
    for (uint32_t ptr : jobj_order) {
        if (jobj_depth[ptr] == 9 && jobj_has_child[ptr]) {
            const Mat4& wm = info.world_mtx[ptr];
            if (std::fabs(wm.m[0][3]) < 0.35f && wm.m[1][3] > max_jobj_y * 0.78f) {
                head_jobj = ptr;
                break;
            }
        }
    }
    auto collapse_bone = [&](uint32_t jb) -> uint32_t {
        if (!jb || !info.world_mtx.count(jb)) return jb;
        // 1. Collapse all descendants of Head bone (jaw/eyes/mouth/bangs) onto solid Head bone
        if (head_jobj) {
            uint32_t cur = jb;
            for (int hop = 0; hop < 8 && cur; ++hop) {
                if (cur == head_jobj) return head_jobj;
                auto it = jobj_parent.find(cur);
                cur = (it != jobj_parent.end()) ? it->second : 0u;
            }
        }
        // 2. Collapse deep finger phalanges (depth >= 14, |x| > 28% height) onto depth-13 Palm/Hand bone
        if (jobj_depth[jb] >= 14 && std::fabs(info.world_mtx[jb].m[0][3]) > max_jobj_y * 0.28f) {
            uint32_t cur = jb;
            while (cur && jobj_depth[cur] > 13) {
                auto it = jobj_parent.find(cur);
                cur = (it != jobj_parent.end()) ? it->second : 0u;
            }
            if (cur && info.world_mtx.count(cur)) return cur;
        }
        return jb;
    };

    auto dist2_to_bone = [&](Vec3 p, uint32_t jp) -> float {
        auto it = info.world_mtx.find(jp);
        if (it == info.world_mtx.end()) return 1e30f;
        float dx = p.x - it->second.m[0][3];
        float dy = p.y - it->second.m[1][3];
        float dz = p.z - it->second.m[2][3];
        return dx * dx + dy * dy + dz * dz;
    };

    // 2. Collect template MObj/TObj/VDesc + build clean world-space reference point cloud for weight transfer
    for (uint32_t jptr : info.jobjs_with_dobj) {
        uint32_t jfl = info.jobj_flags[jptr];
        uint32_t cur_d = ReadU32(d, kHsdBias + jptr + 0x10);
        std::unordered_set<uint32_t> seen_d;
        bool is_root_first_dobj = (jptr == info.root_jobj);
        while (cur_d && !seen_d.count(cur_d) && kHsdBias + cur_d + 16 <= reloc_off) {
            seen_d.insert(cur_d);
            uint32_t dnext = ReadU32(d, kHsdBias + cur_d + 4);
            uint32_t mobj  = ReadU32(d, kHsdBias + cur_d + 8);
            uint32_t pobj  = ReadU32(d, kHsdBias + cur_d + 12);

            // Skip root_jobj's DObj[0] (untextured shadow volume) when building body reference points
            bool skip_ref_pts = is_root_first_dobj;
            is_root_first_dobj = false;

            uint32_t mrm = 0, tobj = 0, mat = 0, ped = 0;
            if (mobj && kHsdBias + mobj + 20 <= reloc_off) {
                mrm  = ReadU32(d, kHsdBias + mobj + 4);
                tobj = ReadU32(d, kHsdBias + mobj + 8);
                mat  = ReadU32(d, kHsdBias + mobj + 12);
                ped  = ReadU32(d, kHsdBias + mobj + 16);
            }

            uint32_t cur_p = pobj;
            std::unordered_set<uint32_t> seen_p;
            while (cur_p && !seen_p.count(cur_p) && kHsdBias + cur_p + 24 <= reloc_off) {
                seen_p.insert(cur_p);
                uint32_t pnext  = ReadU32(d, kHsdBias + cur_p + 4);
                uint32_t vdesc  = ReadU32(d, kHsdBias + cur_p + 8);
                uint32_t pflags = ReadU32(d, kHsdBias + cur_p + 12);
                uint32_t disp   = ReadU32(d, kHsdBias + cur_p + 16);
                uint32_t envp   = ReadU32(d, kHsdBias + cur_p + 20);
                uint32_t nstrips = pflags >> 16;

                // Parse envelopes
                std::vector<std::vector<std::pair<uint32_t, float>>> env_table;
                if (envp && kHsdBias + envp + 4 <= reloc_off) {
                    for (uint32_t ei = 0; ei < 64; ++ei) {
                        uint32_t eptr = ReadU32(d, kHsdBias + envp + ei * 4);
                        if (!eptr || kHsdBias + eptr + 8 > reloc_off) break;
                        std::vector<std::pair<uint32_t, float>> pairs;
                        for (uint32_t k = 0; k < 8; ++k) {
                            uint32_t jp = ReadU32(d, kHsdBias + eptr + k * 8);
                            float wt = ReadF32(d, kHsdBias + eptr + k * 8 + 4);
                            if (!jp) break;
                            pairs.push_back({jp, wt});
                        }
                        env_table.push_back(std::move(pairs));
                    }
                }

                if (disp && nstrips > 0 && nstrips < 2000) {
                    struct StripInfo { uint32_t vc, st, pt, vb; };
                    std::vector<StripInfo> strips;
                    for (uint32_t si = 0; si < nstrips; ++si) {
                        size_t so = kHsdBias + disp + si * 0x2Cu;
                        if (so + 0x2Cu > reloc_off) break;
                        uint32_t w0 = ReadU32(d, so + 0x20);
                        uint32_t w1 = ReadU32(d, so + 0x24);
                        uint32_t vb = ReadU32(d, so + 0x28);
                        uint32_t vc = w0 >> 16;
                        uint32_t st = (w0 >> 8) & 0xFFu;
                        uint32_t pt = w1 & 0xFFFFu;
                        if (vc >= 3 && st >= 20 && st <= 56 && (pt == 5 || pt == 6)) {
                            strips.push_back({vc, st, pt, vb});
                        }
                    }
                    if (!strips.empty()) {
                        if (!info.template_vdesc && strips[0].st == 36 && tobj && mat && ped == 0) {
                            uint32_t imgd = ReadU32(d, kHsdBias + tobj + 0x4C);
                            if (imgd && kHsdBias + imgd + 12 <= reloc_off) {
                                uint32_t fmt = ReadU32(d, kHsdBias + imgd + 8);
                                if (fmt == 0x0Cu || fmt == 0x0Eu || fmt == 0x0Fu) {
                                    info.template_vdesc = vdesc;
                                    info.template_tobj = tobj;
                                    info.template_mobj_rm = (mrm & ~0x40000000u) | 0x14u;
                                }
                            }
                        }
                        if (!skip_ref_pts) {
                            size_t total_vb = 0;
                            for (auto& s : strips) total_vb += size_t(s.vc) * s.st;
                            size_t vb_cur = size_t(strips[0].vb) + 0x40u;
                            if (vb_cur < 0x40u || vb_cur + total_vb > reloc_off) {
                                vb_cur = (kHsdBias + disp >= total_vb) ? (kHsdBias + disp - total_vb) : 0;
                            }
                            if (vb_cur >= 0x40u && vb_cur + total_vb <= reloc_off) {
                                for (auto& s : strips) {
                                    for (uint32_t vi = 0; vi < s.vc; ++vi) {
                                        size_t vo = vb_cur + size_t(vi) * s.st;
                                        Vec3 p{ReadF32(d, vo), ReadF32(d, vo + 4), ReadF32(d, vo + 8)};
                                        float bf = ReadF32(d, vo + 12);
                                        if (!std::isfinite(p.x) || !std::isfinite(p.y) || !std::isfinite(p.z)) continue;
                                        int bidx = (std::isfinite(bf) && bf >= 0.0f) ? int(std::lround(bf / 3.0f)) : -1;
                                        uint32_t owner_jobj = info.root_jobj;
                                        if (bidx >= 0 && size_t(bidx) < env_table.size() && !env_table[size_t(bidx)].empty()) {
                                            const auto& pairs = env_table[size_t(bidx)];
                                            if (pairs.size() == 1) {
                                                owner_jobj = pairs[0].first;
                                                auto it = info.world_mtx.find(owner_jobj);
                                                if (it != info.world_mtx.end()) {
                                                    // Exact default.xbe 0x14870 / 0x1D4DF rule:
                                                    // On JOBJ_SKELETON_ROOT (flags & 2), 1-bone verts are in bone-local space.
                                                    // On non-root JObjs (e.g. Yugo/Stun/Bakuryu), 1-bone verts are ALREADY in bind-pose
                                                    // world space (0x1D4E6 multiplies JObj->mtx * JObj->inv_mtx)!
                                                    if (jfl & 2u) {
                                                        p = XformPt(it->second, p);
                                                    } else {
                                                        Vec3 xp = XformPt(it->second, p);
                                                        if (dist2_to_bone(xp, owner_jobj) < dist2_to_bone(p, owner_jobj)) {
                                                            p = xp;
                                                        }
                                                    }
                                                }
                                            } else {
                                                // Multi-bone envelope vertex is already in bind-pose world space; pick strongest bone
                                                float best_w = -1.0f;
                                                for (auto& pr : pairs) {
                                                    if (pr.second > best_w && info.world_mtx.count(pr.first)) {
                                                        best_w = pr.second;
                                                        owner_jobj = pr.first;
                                                    }
                                                }
                                            }
                                        } else {
                                            owner_jobj = jptr;
                                            auto it = info.world_mtx.find(owner_jobj);
                                            if (it != info.world_mtx.end()) p = XformPt(it->second, p);
                                        }
                                        // Reject outlier/prop/corrupt vertices far (> 5.0 units) from their owning bone
                                        if (owner_jobj == info.root_jobj) continue;
                                        if (dist2_to_bone(p, owner_jobj) > 25.0f) continue;
                                        owner_jobj = collapse_bone(owner_jobj);
                                        info.ref_points.push_back({p, owner_jobj});
                                        info.bbox_min.x = std::min(info.bbox_min.x, p.x);
                                        info.bbox_min.y = std::min(info.bbox_min.y, p.y);
                                        info.bbox_min.z = std::min(info.bbox_min.z, p.z);
                                        info.bbox_max.x = std::max(info.bbox_max.x, p.x);
                                        info.bbox_max.y = std::max(info.bbox_max.y, p.y);
                                        info.bbox_max.z = std::max(info.bbox_max.z, p.z);
                                    }
                                    vb_cur += size_t(s.vc) * s.st;
                                }
                            }
                        }
                    }
                }
                cur_p = pnext;
            }
            cur_d = dnext;
        }
    }

    if (!info.template_vdesc || !info.template_tobj || info.ref_points.empty()) {
        err = "Could not find stride-36 template or reference vertices in original .dat";
        return false;
    }
    return true;
}

// ------------------------------------------------------------ Auto-Align & Auto-Rig (K-NN + 2-Bone Smooth Skinning)

bool AutoScaleAndRig(ImpModel& model, const OrigDatInfo& orig, const ImportOptions& opts,
                     uint32_t& out_bones_used, std::string& err) {
    if (opts.manual_rig && (!model.has_manual_skin || model.joints.empty())) {
        err = "Manual Rig butuh file .GLB yang sudah ada armature/skin (JOINTS_0 & WEIGHTS_0 dari Blender/Mixamo)! Pilih Auto-Rig untuk model tanpa tulang.";
        return false;
    }

    auto rotate_y = [&](int deg) {
        deg = ((deg % 360) + 360) % 360;
        if (deg == 0) return;
        float rad = float(deg) * (kPi / 180.0f);
        float cr = std::cos(rad), sr = std::sin(rad);
        for (auto& v : model.verts) {
            float x = v.pos.x * cr + v.pos.z * sr;
            float z = -v.pos.x * sr + v.pos.z * cr;
            v.pos.x = x; v.pos.z = z;
            float nx = v.nrm.x * cr + v.nrm.z * sr;
            float nz = -v.nrm.x * sr + v.nrm.z * cr;
            v.nrm.x = nx; v.nrm.z = nz;
        }
        for (auto& j : model.joints) {
            float x = j.pos.x * cr + j.pos.z * sr;
            float z = -j.pos.x * sr + j.pos.z * cr;
            j.pos.x = x; j.pos.z = z;
        }
    };

    // 1. Auto-detect T-pose arm axis (Bloody Roar arms stretch along X, toes/face point +Z!)
    Vec3 raw_lo{1e9f, 1e9f, 1e9f}, raw_hi{-1e9f, -1e9f, -1e9f};
    for (const auto& v : model.verts) {
        raw_lo.x = std::min(raw_lo.x, v.pos.x); raw_hi.x = std::max(raw_hi.x, v.pos.x);
        raw_lo.y = std::min(raw_lo.y, v.pos.y); raw_hi.y = std::max(raw_hi.y, v.pos.y);
        raw_lo.z = std::min(raw_lo.z, v.pos.z); raw_hi.z = std::max(raw_hi.z, v.pos.z);
    }
    if ((raw_hi.z - raw_lo.z) > (raw_hi.x - raw_lo.x) * 1.45f) {
        rotate_y(270);  // -90 deg aligns Z-arms -> X-arms and +X front -> +Z front
    }

    // 1b. Auto-detect floor-length dress/gown AND front vs back (+Z forward!)
    bool is_dress = false;
    {
        float x0 = 1e9f, x1 = -1e9f, y0 = 1e9f, y1 = -1e9f;
        for (const auto& v : model.verts) {
            x0 = std::min(x0, v.pos.x); x1 = std::max(x1, v.pos.x);
            y0 = std::min(y0, v.pos.y); y1 = std::max(y1, v.pos.y);
        }
        float h = std::max(y1 - y0, 1e-4f);
        float cx_r = 0.5f * (x0 + x1);
        float bot_x0 = 1e9f, bot_x1 = -1e9f, bot_z0 = 1e9f, bot_z1 = -1e9f;
        float ank_z0 = 1e9f, ank_z1 = -1e9f;
        float wst_x0 = 1e9f, wst_x1 = -1e9f;
        double foot_z = 0.0, ankle_z = 0.0, chest_z = 0.0, arm_z = 0.0;
        size_t foot_n = 0, ankle_n = 0, chest_n = 0, arm_n = 0;
        for (const auto& v : model.verts) {
            float ry = (v.pos.y - y0) / h;
            if (ry < 0.08f) {
                foot_z += v.pos.z; foot_n++;
                bot_x0 = std::min(bot_x0, v.pos.x); bot_x1 = std::max(bot_x1, v.pos.x);
                bot_z0 = std::min(bot_z0, v.pos.z); bot_z1 = std::max(bot_z1, v.pos.z);
            }
            if (ry >= 0.08f && ry <= 0.16f) {
                ank_z0 = std::min(ank_z0, v.pos.z); ank_z1 = std::max(ank_z1, v.pos.z);
            }
            if (ry >= 0.12f && ry <= 0.28f) { ankle_z += v.pos.z; ankle_n++; }
            if (ry >= 0.40f && ry <= 0.50f) {
                wst_x0 = std::min(wst_x0, v.pos.x); wst_x1 = std::max(wst_x1, v.pos.x);
            }
            if (ry >= 0.55f && ry <= 0.82f && std::fabs(v.pos.x - cx_r) < 0.16f * h) {
                chest_z += v.pos.z; chest_n++;
            }
            if (ry >= 0.50f && ry <= 0.88f && std::fabs(v.pos.x - cx_r) > 0.18f * h) {
                arm_z += v.pos.z; arm_n++;
            }
        }
        float bot_span_x = (bot_x1 > bot_x0) ? (bot_x1 - bot_x0) : 0.0f;
        float bot_span_z = (bot_z1 > bot_z0) ? (bot_z1 - bot_z0) : 0.0f;
        float ank_span_z = (ank_z1 > ank_z0) ? (ank_z1 - ank_z0) : 0.0f;
        float wst_span_x = (wst_x1 > wst_x0) ? (wst_x1 - wst_x0) : 0.0f;
        // Wide floor-length dress/gown flares at bottom & ankles -> foot-vs-ankle Z would falsely flip 180!
        is_dress = (bot_span_z > 0.20f * h) || (bot_span_x > 0.30f * h) ||
                   (ank_span_z > 0.16f * h) || (wst_span_x > 1e-4f && bot_span_x > 1.35f * wst_span_x);
        if (!is_dress) {
            if (foot_n > 0 && ankle_n > 0) {
                float dz = float(foot_z / double(foot_n) - ankle_z / double(ankle_n));
                if (dz < -0.008f * h) rotate_y(180);  // Flip backwards character to face +Z
            }
        } else {
            // For dresses/gowns, chest protrudes forward (+Z) relative to arm/shoulder centerline
            if (chest_n > 0 && arm_n > 0) {
                float dz = float(chest_z / double(chest_n) - arm_z / double(arm_n));
                if (dz < -0.015f * h) rotate_y(180);
            }
        }
    }
    // 1c. Apply user manual Y rotation override on top
    rotate_y(opts.rot_y_deg);

    // 2. Compute imported bbox and align feet/spine-center/height to original Human fighter
    Vec3 lo{1e9f, 1e9f, 1e9f}, hi{-1e9f, -1e9f, -1e9f};
    for (const auto& v : model.verts) {
        lo.x = std::min(lo.x, v.pos.x); lo.y = std::min(lo.y, v.pos.y); lo.z = std::min(lo.z, v.pos.z);
        hi.x = std::max(hi.x, v.pos.x); hi.y = std::max(hi.y, v.pos.y); hi.z = std::max(hi.z, v.pos.z);
    }
    float imp_h = std::max(hi.y - lo.y, 1e-4f);
    float orig_h = std::max(orig.bbox_max.y - orig.bbox_min.y, 10.0f);
    float user_s = std::clamp(float(opts.scale_pct) / 100.0f, 0.5f, 1.8f);
    float scale = (orig_h / imp_h) * user_s;

    float imp_cx = 0.5f * (lo.x + hi.x);
    float orig_cx = 0.5f * (orig.bbox_min.x + orig.bbox_max.x);
    // Align Z on the TORSO core (immune to wide ballgowns, long hair, capes, or hats pulling bbox Z!)
    double imp_tz_sum = 0.0; size_t imp_tz_n = 0;
    for (const auto& v : model.verts) {
        float ry = (v.pos.y - lo.y) / imp_h;
        if (ry >= 0.40f && ry <= 0.78f && std::fabs(v.pos.x - imp_cx) < 0.16f * imp_h) {
            imp_tz_sum += v.pos.z; imp_tz_n++;
        }
    }
    float imp_cz = imp_tz_n > 0 ? float(imp_tz_sum / double(imp_tz_n)) : 0.5f * (lo.z + hi.z);

    double orig_tz_sum = 0.0; size_t orig_tz_n = 0;
    for (const auto& rp : orig.ref_points) {
        float ry = (rp.pos.y - orig.bbox_min.y) / orig_h;
        if (ry >= 0.40f && ry <= 0.78f && std::fabs(rp.pos.x - orig_cx) < 0.16f * orig_h) {
            orig_tz_sum += rp.pos.z; orig_tz_n++;
        }
    }
    float orig_cz = orig_tz_n > 0 ? float(orig_tz_sum / double(orig_tz_n)) : 0.5f * (orig.bbox_min.z + orig.bbox_max.z);

    for (auto& v : model.verts) {
        v.pos.x = (v.pos.x - imp_cx) * scale + orig_cx;
        v.pos.y = (v.pos.y - lo.y) * scale + orig.bbox_min.y;
        v.pos.z = (v.pos.z - imp_cz) * scale + orig_cz;
    }
    for (auto& j : model.joints) {
        j.pos.x = (j.pos.x - imp_cx) * scale + orig_cx;
        j.pos.y = (j.pos.y - lo.y) * scale + orig.bbox_min.y;
        j.pos.z = (j.pos.z - imp_cz) * scale + orig_cz;
    }

    // 3. Build 3D spatial hash over original fighter reference vertices for K-NN weight transfer
    float cell = std::max(orig_h / 20.0f, 0.5f);
    float inv_cell = 1.0f / cell;
    auto cell_key = [](int32_t x, int32_t y, int32_t z) -> int64_t {
        return (int64_t(x & 0x1FFFFF) << 42) | (int64_t(y & 0x1FFFFF) << 21) | int64_t(z & 0x1FFFFF);
    };
    std::unordered_map<int64_t, std::vector<uint32_t>> grid;
    grid.reserve(orig.ref_points.size() / 4);
    std::unordered_set<uint32_t> ref_bone_set;
    for (uint32_t i = 0; i < orig.ref_points.size(); ++i) {
        const Vec3& p = orig.ref_points[i].pos;
        ref_bone_set.insert(orig.ref_points[i].jobj_ptr);
        int32_t gx = int32_t(std::floor(p.x * inv_cell));
        int32_t gy = int32_t(std::floor(p.y * inv_cell));
        int32_t gz = int32_t(std::floor(p.z * inv_cell));
        grid[cell_key(gx, gy, gz)].push_back(i);
    }

    auto bone_pos = [&](uint32_t jb, Vec3& out_p) -> bool {
        auto it = orig.world_mtx.find(jb);
        if (it == orig.world_mtx.end()) return false;
        out_p = {it->second.m[0][3], it->second.m[1][3], it->second.m[2][3]};
        return true;
    };
    auto bone_dist = [&](uint32_t a, uint32_t b_j) -> float {
        Vec3 pa, pb;
        if (!bone_pos(a, pa) || !bone_pos(b_j, pb)) return 1e9f;
        float dx = pa.x - pb.x, dy = pa.y - pb.y, dz = pa.z - pb.z;
        return std::sqrt(dx * dx + dy * dy + dz * dz);
    };

    // Classify target fighter skeleton landmarks (arms, legs, pelvis, thighs)
    auto is_left_leg_bone = [&](uint32_t jb) -> bool {
        Vec3 bp;
        return bone_pos(jb, bp) && (bp.x - orig_cx) < -0.025f * orig_h && bp.y < orig.bbox_min.y + 0.59f * orig_h;
    };
    auto is_right_leg_bone = [&](uint32_t jb) -> bool {
        Vec3 bp;
        return bone_pos(jb, bp) && (bp.x - orig_cx) > 0.025f * orig_h && bp.y < orig.bbox_min.y + 0.59f * orig_h;
    };
    auto is_arm_bone_side = [&](uint32_t jb, float side_sign) -> bool {
        Vec3 bp;
        return bone_pos(jb, bp) && ((bp.x - orig_cx) * side_sign) > 0.075f * orig_h &&
               bp.y > orig.bbox_min.y + 0.62f * orig_h;
    };

    // Find target fighter's Pelvis root bone & Left/Right Upper Thigh bones (for dress & cross-leg seam guard)
    uint32_t pelvis_bone = 0, left_thigh_bone = 0, right_thigh_bone = 0;
    float best_pelvis_score = 1e9f, best_lt_y = -1e9f, best_rt_y = -1e9f;
    for (uint32_t jb : ref_bone_set) {
        Vec3 bp;
        if (!bone_pos(jb, bp)) continue;
        float ry = (bp.y - orig.bbox_min.y) / orig_h;
        if (std::fabs(bp.x - orig_cx) < 0.035f * orig_h && ry >= 0.45f && ry <= 0.65f) {
            float sc = std::fabs(ry - 0.54f) + (orig.valid_inv_mtx.count(jb) ? 0.0f : 0.5f);
            if (sc < best_pelvis_score) { best_pelvis_score = sc; pelvis_bone = jb; }
        }
        if (is_left_leg_bone(jb) && ry >= 0.40f && ry <= 0.55f) {
            float sc = bp.y + (orig.valid_inv_mtx.count(jb) ? 10.0f : 0.0f);
            if (sc > best_lt_y) { best_lt_y = sc; left_thigh_bone = jb; }
        }
        if (is_right_leg_bone(jb) && ry >= 0.40f && ry <= 0.55f) {
            float sc = bp.y + (orig.valid_inv_mtx.count(jb) ? 10.0f : 0.0f);
            if (sc > best_rt_y) { best_rt_y = sc; right_thigh_bone = jb; }
        }
    }

    // MANUAL RIG MODE: Preserve the modder's exact Blender/Mixamo vertex positions & skin weights!
    // Maps each GLB skin joint -> Bloody Roar JObj bone via:
    //   1) Exact hex JObj name (e.g. "0x597f4" / "JObj_597f4"),
    //   2) Standard Mixamo / Blender / Humanoid bone names (Head, Neck, Chest, Spine, Pelvis, L/R limbs),
    //   3) Nearest 3D Bloody Roar bone (same-side locked so Left/Right limbs never cross!).
    if (opts.manual_rig) {
        auto to_lower = [](const std::string& s) {
            std::string r = s;
            for (char& c : r) c = char(std::tolower(static_cast<unsigned char>(c)));
            return r;
        };
        auto find_best_bone = [&](float target_rx, float target_ry, int side_req /* -1, 0, +1 */) -> uint32_t {
            uint32_t best = pelvis_bone ? pelvis_bone : orig.root_jobj;
            float best_d = 1e9f;
            float tx = orig_cx + target_rx * orig_h;
            float ty = orig.bbox_min.y + target_ry * orig_h;
            for (uint32_t jb : ref_bone_set) {
                Vec3 bp;
                if (!bone_pos(jb, bp)) continue;
                if (side_req < 0 && (bp.x - orig_cx) > -0.02f * orig_h) continue;
                if (side_req > 0 && (bp.x - orig_cx) <  0.02f * orig_h) continue;
                float dx = bp.x - tx, dy = bp.y - ty;
                float d = dx * dx + dy * dy;
                if (d < best_d) { best_d = d; best = jb; }
            }
            return best;
        };
        uint32_t b_head  = find_best_bone(0.0f, 0.90f, 0);
        uint32_t b_neck  = find_best_bone(0.0f, 0.85f, 0);
        uint32_t b_chest = find_best_bone(0.0f, 0.72f, 0);
        uint32_t b_spine = find_best_bone(0.0f, 0.62f, 0);
        uint32_t b_pelv  = pelvis_bone ? pelvis_bone : find_best_bone(0.0f, 0.54f, 0);
        // Side helpers: Bloody Roar +X = character's Left (viewer's right when facing +Z), -X = character's Right
        auto pick_side_bone = [&](int side, float rx_mag, float ry) -> uint32_t {
            return find_best_bone(float(side) * rx_mag, ry, side);
        };

        std::vector<uint32_t> joint_to_br(model.joints.size(), b_pelv);
        for (size_t ji = 0; ji < model.joints.size(); ++ji) {
            const auto& jnt = model.joints[ji];
            std::string nl = to_lower(jnt.name);
            uint32_t mapped = 0;

            // 1. Direct hex offset match (e.g. "jobj_0x597f4" or "0x597f4")
            size_t hx = nl.find("0x");
            if (hx != std::string::npos) {
                uint32_t ptr = uint32_t(std::strtoul(nl.c_str() + hx + 2, nullptr, 16));
                if (ptr && orig.world_mtx.count(ptr)) mapped = ptr;
            }

            // 2. Semantic Mixamo / Blender / Humanoid bone name match
            if (!mapped && !nl.empty()) {
                auto has = [&](const char* tok) { return nl.find(tok) != std::string::npos; };
                int side = 0;
                if (has("left") || has(".l") || has("_l") || nl.rfind("l_", 0) == 0) side = +1;
                else if (has("right") || has(".r") || has("_r") || nl.rfind("r_", 0) == 0) side = -1;
                // Verify side sign against joint's actual X coordinate if joint is clearly off-center
                if (side != 0 && std::fabs(jnt.pos.x - orig_cx) > 0.04f * orig_h) {
                    side = (jnt.pos.x >= orig_cx) ? +1 : -1;
                }
                if (has("head") || has("jaw") || has("eye") || has("hair")) mapped = b_head;
                else if (has("neck")) mapped = b_neck;
                else if (has("pelvis") || has("hips") || has("hip") || has("root")) mapped = b_pelv;
                else if (has("upperchest") || has("chest") || has("spine2") || has("spine1")) mapped = b_chest;
                else if (has("spine") || has("waist") || has("torso")) mapped = b_spine;
                else if (side != 0) {
                    if (has("shoulder") || has("clavicle")) mapped = pick_side_bone(side, 0.10f, 0.82f);
                    else if (has("forearm") || has("lowerarm") || has("elbow")) mapped = pick_side_bone(side, 0.28f, 0.82f);
                    else if (has("hand") || has("wrist") || has("finger") || has("thumb") || has("index") || has("middle") || has("ring") || has("pinky")) mapped = pick_side_bone(side, 0.39f, 0.82f);
                    else if (has("upperarm") || has("arm") || has("bicep")) mapped = pick_side_bone(side, 0.18f, 0.82f);
                    else if (has("upleg") || has("thigh")) mapped = pick_side_bone(side, 0.06f, 0.48f);
                    else if (has("foot") || has("toe") || has("ankle")) mapped = pick_side_bone(side, 0.06f, 0.06f);
                    else if (has("leg") || has("shin") || has("calf") || has("knee")) mapped = pick_side_bone(side, 0.06f, 0.26f);
                }
            }

            // 3. Fallback: nearest 3D Bloody Roar reference bone (with left/right side protection)
            if (!mapped) {
                float best_d2 = 1e30f;
                float jdx = jnt.pos.x - orig_cx;
                for (uint32_t jb : ref_bone_set) {
                    Vec3 bp;
                    if (!bone_pos(jb, bp)) continue;
                    float bdx = bp.x - orig_cx;
                    if (std::fabs(jdx) > 0.03f * orig_h && std::fabs(bdx) > 0.03f * orig_h && (jdx * bdx) < 0.0f) continue;
                    float dx = jnt.pos.x - bp.x, dy = jnt.pos.y - bp.y, dz = jnt.pos.z - bp.z;
                    float d2 = dx * dx + dy * dy + dz * dz;
                    if (d2 < best_d2) { best_d2 = d2; mapped = jb; }
                }
            }
            joint_to_br[ji] = mapped ? mapped : b_pelv;
        }

        for (auto& v : model.verts) {
            uint32_t ba = (v.src_joint_a >= 0 && size_t(v.src_joint_a) < joint_to_br.size())
                              ? joint_to_br[size_t(v.src_joint_a)]
                              : b_pelv;
            uint32_t bb = (v.src_joint_b >= 0 && size_t(v.src_joint_b) < joint_to_br.size())
                              ? joint_to_br[size_t(v.src_joint_b)]
                              : 0u;
            v.bone_a = ba;
            v.bone_b = 0;
            v.weight_q = 4;
            if (bb && bb != ba && v.src_weight_b >= 0.22f &&
                orig.valid_inv_mtx.count(ba) && orig.valid_inv_mtx.count(bb) &&
                bone_dist(ba, bb) < 6.0f) {
                if (v.src_weight_b >= 0.375f) {
                    if (ba < bb) { v.bone_a = ba; v.bone_b = bb; }
                    else         { v.bone_a = bb; v.bone_b = ba; }
                    v.weight_q = 2;  // 50/50
                } else {
                    v.bone_a = ba;
                    v.bone_b = bb;
                    v.weight_q = 3;  // 75/25
                }
            }
        }

        std::unordered_set<uint32_t> used_bones;
        for (const auto& v : model.verts) {
            used_bones.insert(v.bone_a);
            if (v.bone_b) used_bones.insert(v.bone_b);
        }
        out_bones_used = uint32_t(used_bones.size());
        return true;
    }

    // Measure original fighter's arm skeleton geometry (arm height, Z, and half-span)
    double orig_ay_sum = 0.0, orig_az_sum = 0.0;
    size_t orig_a_n = 0;
    float orig_arm_half = 0.0f;
    for (const auto& rp : orig.ref_points) {
        float ax = std::fabs(rp.pos.x - orig_cx);
        if (ax > 0.18f * orig_h && rp.pos.y > orig.bbox_min.y + 0.60f * orig_h) {
            orig_ay_sum += rp.pos.y;
            orig_az_sum += rp.pos.z;
            orig_a_n++;
            orig_arm_half = std::max(orig_arm_half, ax);
        }
    }
    float orig_arm_y = orig_a_n > 0 ? float(orig_ay_sum / double(orig_a_n)) : (orig.bbox_min.y + 0.81f * orig_h);
    float orig_arm_z = orig_a_n > 0 ? float(orig_az_sum / double(orig_a_n)) : orig_cz;
    if (orig_arm_half < 0.25f * orig_h) orig_arm_half = std::max(0.5f * (orig.bbox_max.x - orig.bbox_min.x), 0.35f * orig_h);

    // Marching Per-Side Arm Tracker on imported model:
    // Tracks BOTH horizontal T-pose AND downward-angled A-pose arms (up to ~65 deg slope),
    // while COMPLETELY ignoring wide ballgowns below and wide sun hats above!
    float shoulder_x = 0.13f * orig_h;
    double sh_y_sum = 0.0; size_t sh_y_n = 0;
    for (const auto& v : model.verts) {
        float ax = std::fabs(v.pos.x - orig_cx);
        float ry = (v.pos.y - orig.bbox_min.y) / orig_h;
        if (ax >= 0.14f * orig_h && ax <= 0.24f * orig_h && ry >= 0.65f && ry <= 0.88f) {
            sh_y_sum += v.pos.y; sh_y_n++;
        }
    }
    float imp_shoulder_y = sh_y_n > 0 ? float(sh_y_sum / double(sh_y_n)) : orig_arm_y;

    constexpr int kArmBins = 16;
    float arm_bin_w = 0.032f * orig_h;  // covers |x| from 0.13h up to 0.64h
    bool arm_bin_ok[2][kArmBins]{};
    float arm_bin_y[2][kArmBins]{};
    float arm_bin_z[2][kArmBins]{};
    float imp_arm_half[2] = {shoulder_x + 0.15f * orig_h, shoulder_x + 0.15f * orig_h};
    float arm_ratio[2] = {1.0f, 1.0f};

    for (int s = 0; s < 2; ++s) {
        float sign = (s == 0) ? -1.0f : 1.0f;
        float cur_y = imp_shoulder_y;
        int empty_streak = 0;
        float max_ax = shoulder_x + 0.05f * orig_h;
        for (int bi = 0; bi < kArmBins; ++bi) {
            float x_lo = shoulder_x + float(bi) * arm_bin_w;
            float x_hi = x_lo + arm_bin_w;
            double ys = 0.0, zs = 0.0;
            size_t cnt = 0;
            float b_max_ax = 0.0f;
            for (const auto& v : model.verts) {
                float dx = (v.pos.x - orig_cx) * sign;
                if (dx < x_lo || dx >= x_hi) continue;
                if (v.pos.y < orig.bbox_min.y + 0.40f * orig_h || v.pos.y > orig.bbox_min.y + 0.90f * orig_h) continue;
                if (std::fabs(v.pos.y - cur_y) > 0.14f * orig_h) continue;
                ys += v.pos.y; zs += v.pos.z; cnt++;
                b_max_ax = std::max(b_max_ax, dx);
            }
            if (cnt >= 3) {
                arm_bin_ok[s][bi] = true;
                arm_bin_y[s][bi] = float(ys / double(cnt));
                arm_bin_z[s][bi] = float(zs / double(cnt));
                cur_y = arm_bin_y[s][bi];
                max_ax = std::max(max_ax, b_max_ax);
                empty_streak = 0;
            } else {
                empty_streak++;
                if (bi >= 2 && empty_streak >= 2) break;
            }
        }
        imp_arm_half[s] = max_ax;
        // Clamp bind-pose arm extension to natural range so elbow/wrist pivots match the fighter without over-stretching
        arm_ratio[s] = std::clamp((orig_arm_half - shoulder_x) / std::max(imp_arm_half[s] - shoulder_x, 0.5f), 0.82f, 1.38f);
    }

    // Bind-Pose Arm Retargeting:
    // Conform arm vertices (v.pos & v.nrm) directly onto the target fighter's horizontal T-pose arm bone line!
    // Why this fixes crumpled elbows & tiny/frozen hands:
    // - On T-pose models with shorter/lower arms (e.g. Hinata on Yugo, Dimitrescu on Alice), moving the actual
    //   arm mesh so elbow sits ON the fighter's elbow pivot and wrist sits ON the fighter's wrist pivot prevents
    //   elbow/wrist rotations from folding the forearm backwards into the chest!
    // - On A-pose models (arms angled downward 25-55 deg), rotating & lifting the arm slices straightens them
    //   into true T-pose so punches & guard animations match the fighter naturally instead of clipping ribs!
    auto sample_arm_curve = [&](int s, float abs_dx, float& out_y, float& out_z, float& out_slope) -> bool {
        float bf = (abs_dx - shoulder_x) / arm_bin_w;
        int b0 = std::clamp(int(std::floor(bf)), 0, kArmBins - 1);
        int b1 = std::min(b0 + 1, kArmBins - 1);
        int use0 = -1, use1 = -1;
        for (int r = 0; r <= 2 && use0 < 0; ++r) {
            if (b0 - r >= 0 && arm_bin_ok[s][b0 - r]) use0 = b0 - r;
            else if (b0 + r < kArmBins && arm_bin_ok[s][b0 + r]) use0 = b0 + r;
        }
        if (use0 < 0) return false;
        use1 = arm_bin_ok[s][b1] ? b1 : use0;
        float frac = std::clamp(bf - float(b0), 0.0f, 1.0f);
        if (use0 == b0 && use1 == b1 && b0 != b1) {
            out_y = arm_bin_y[s][b0] * (1.0f - frac) + arm_bin_y[s][b1] * frac;
            out_z = arm_bin_z[s][b0] * (1.0f - frac) + arm_bin_z[s][b1] * frac;
        } else {
            out_y = arm_bin_y[s][use0];
            out_z = arm_bin_z[s][use0];
        }
        // Estimate smooth local arm slope dy/dx across valid neighbors
        int bl = use0, br = use0;
        if (use0 > 0 && arm_bin_ok[s][use0 - 1]) bl = use0 - 1;
        if (use0 + 1 < kArmBins && arm_bin_ok[s][use0 + 1]) br = use0 + 1;
        out_slope = (br > bl) ? ((arm_bin_y[s][br] - arm_bin_y[s][bl]) / (float(br - bl) * arm_bin_w)) : 0.0f;
        return true;
    };

    std::vector<int8_t> vert_arm_side(model.verts.size(), 0);
    for (size_t vi = 0; vi < model.verts.size(); ++vi) {
        auto& v = model.verts[vi];
        float dx_c = v.pos.x - orig_cx;
        float abs_dx = std::fabs(dx_c);
        if (abs_dx <= shoulder_x || v.pos.y < orig.bbox_min.y + 0.40f * orig_h ||
            v.pos.y > orig.bbox_min.y + 0.90f * orig_h) {
            continue;
        }
        int s = (dx_c < 0.0f) ? 0 : 1;
        float sign = (s == 0) ? -1.0f : 1.0f;
        float ty = 0.0f, tz = 0.0f, slope = 0.0f;
        if (!sample_arm_curve(s, abs_dx, ty, tz, slope)) continue;
        if (std::fabs(v.pos.y - ty) > 0.11f * orig_h) continue;

        float arm_span = std::max(imp_arm_half[s] - shoulder_x, 0.5f);
        float t = std::clamp((abs_dx - shoulder_x) / arm_span, 0.0f, 1.0f);
        // Smooth C1 ease-in across shoulder->bicep (zero kink at shoulder seam, 100% aligned from elbow->hand!)
        float blend = std::clamp(t * 2.2f, 0.0f, 1.0f);
        blend = blend * blend * (3.0f - 2.0f * blend);

        float ly = v.pos.y - ty;
        float lz = v.pos.z - tz;
        // Un-tilt sloped A-pose arm cross-section smoothly into horizontal T-pose
        float theta = std::clamp(std::atan2(slope, 1.0f), -1.15f, 0.65f) * blend;
        float ct = std::cos(-theta), st = std::sin(-theta);
        float lx_rot = -ly * st;
        float ly_rot =  ly * ct;

        // Preserve natural forearm/hand girth when extending petite arms to fighter reach
        float girth = 1.0f + (std::clamp(std::sqrt(arm_ratio[s]), 1.0f, 1.16f) - 1.0f) * blend;
        float ext_ratio = 1.0f + (arm_ratio[s] - 1.0f) * blend;
        float new_abs_x = shoulder_x + (abs_dx - shoulder_x) * ext_ratio + lx_rot;
        float new_y = ty + (orig_arm_y - ty) * blend + ly_rot * girth;
        float new_z = tz + (orig_arm_z - tz) * blend * 0.85f + lz * girth;

        v.pos.x = orig_cx + sign * new_abs_x;
        v.pos.y = new_y;
        v.pos.z = new_z;

        // Rotate normal consistently for smooth shading
        float nx_lat = v.nrm.x * sign;
        float n_lat_r = nx_lat * ct - v.nrm.y * st;
        float n_y_r   = nx_lat * st + v.nrm.y * ct;
        v.nrm = Normalize({n_lat_r * sign, n_y_r, v.nrm.z});

        if (t > 0.14f) vert_arm_side[vi] = int8_t(s == 0 ? -1 : 1);
    }

    constexpr size_t kKnn = 12;
    struct Cand { float d2; uint32_t bone; };
    std::vector<Cand> cands;
    cands.reserve(128);

    auto assign_pair = [&](ImpVertex& v, uint32_t ba, uint32_t bb) {
        if (ba && bb && ba != bb && orig.valid_inv_mtx.count(ba) && orig.valid_inv_mtx.count(bb)) {
            if (ba < bb) { v.bone_a = ba; v.bone_b = bb; }
            else         { v.bone_a = bb; v.bone_b = ba; }
            v.weight_q = 2;
        } else {
            v.bone_a = ba ? ba : (bb ? bb : orig.root_jobj);
            v.bone_b = 0;
            v.weight_q = 4;
        }
    };

    for (size_t vi = 0; vi < model.verts.size(); ++vi) {
        auto& v = model.verts[vi];
        float dx_c = v.pos.x - orig_cx;
        float abs_dx = std::fabs(dx_c);

        // Floor-length dress/ballgown lower skirt: bind smoothly to Pelvis + Thighs (never shins/feet!)
        // so high kicks & wide stances sway the skirt naturally with ZERO tearing!
        if (is_dress && pelvis_bone && v.pos.y < orig.bbox_min.y + 0.48f * orig_h) {
            if (abs_dx < 0.065f * orig_h) {
                v.bone_a = pelvis_bone; v.bone_b = 0; v.weight_q = 4;
            } else if (dx_c < 0.0f) {
                assign_pair(v, pelvis_bone, left_thigh_bone);
            } else {
                assign_pair(v, pelvis_bone, right_thigh_bone);
            }
            continue;
        }

        // Because arm vertices were already conformed onto the fighter's exact bind-pose arm bones,
        // qp == v.pos directly — every vertex matches its owning joint pivot 1:1!
        Vec3 qp = v.pos;
        float arm_lock_sign = float(vert_arm_side[vi]);

        bool reject_lleg = false, reject_rleg = false;
        if (!is_dress && v.pos.y < orig.bbox_min.y + 0.50f * orig_h) {
            if (dx_c < -0.004f * orig_h) reject_rleg = true;
            else if (dx_c > 0.004f * orig_h) reject_lleg = true;
        }
        // Long hair / jacket tails hanging behind the back: never glue to left/right thigh bones!
        if (v.pos.z < orig_cz - 0.055f * orig_h && v.pos.y > orig.bbox_min.y + 0.40f * orig_h &&
            abs_dx < 0.16f * orig_h) {
            reject_lleg = true;
            reject_rleg = true;
        }

        auto accept_bone = [&](uint32_t jb, bool strict) -> bool {
            if (strict && arm_lock_sign != 0.0f && !is_arm_bone_side(jb, arm_lock_sign)) return false;
            if (strict && reject_lleg && is_left_leg_bone(jb)) return false;
            if (strict && reject_rleg && is_right_leg_bone(jb)) return false;
            return true;
        };

        int32_t gx = int32_t(std::floor(qp.x * inv_cell));
        int32_t gy = int32_t(std::floor(qp.y * inv_cell));
        int32_t gz = int32_t(std::floor(qp.z * inv_cell));
        cands.clear();

        for (int pass = 0; pass < 2 && cands.empty(); ++pass) {
            bool strict = (pass == 0);
            for (int rad_c = 1; rad_c <= 4 && cands.size() < kKnn * 2; ++rad_c) {
                cands.clear();
                for (int dz = -rad_c; dz <= rad_c; ++dz)
                    for (int dy = -rad_c; dy <= rad_c; ++dy)
                        for (int dx = -rad_c; dx <= rad_c; ++dx) {
                            auto it = grid.find(cell_key(gx + dx, gy + dy, gz + dz));
                            if (it == grid.end()) continue;
                            for (uint32_t ri : it->second) {
                                const auto& rp = orig.ref_points[ri];
                                if (!accept_bone(rp.jobj_ptr, strict)) continue;
                                float ex = qp.x - rp.pos.x;
                                float ey = qp.y - rp.pos.y;
                                float ez = qp.z - rp.pos.z;
                                cands.push_back({ex * ex + ey * ey + ez * ez, rp.jobj_ptr});
                            }
                        }
            }
            if (cands.empty()) {
                for (const auto& rp : orig.ref_points) {
                    if (!accept_bone(rp.jobj_ptr, strict)) continue;
                    float ex = qp.x - rp.pos.x, ey = qp.y - rp.pos.y, ez = qp.z - rp.pos.z;
                    cands.push_back({ex * ex + ey * ey + ez * ez, rp.jobj_ptr});
                }
            }
        }

        size_t take = std::min(kKnn, cands.size());
        std::nth_element(cands.begin(), cands.begin() + take, cands.end(),
                         [](const Cand& a, const Cand& b_c) { return a.d2 < b_c.d2; });

        // Distance-weighted vote among the K nearest original fighter vertices
        std::array<std::pair<uint32_t, float>, kKnn> votes{};
        size_t nvotes = 0;
        for (size_t i = 0; i < take; ++i) {
            float w = 1.0f / (cands[i].d2 + 0.04f);
            uint32_t jb = cands[i].bone;
            bool merged = false;
            for (size_t k = 0; k < nvotes; ++k) {
                if (votes[k].first == jb) { votes[k].second += w; merged = true; break; }
            }
            if (!merged && nvotes < kKnn) votes[nvotes++] = {jb, w};
        }
        std::sort(votes.begin(), votes.begin() + nvotes,
                  [](const auto& a, const auto& b_v) { return a.second > b_v.second; });

        v.bone_a = nvotes > 0 ? votes[0].first : orig.root_jobj;
        v.bone_b = 0;
        v.weight_q = 4;

        // Smooth 2-bone joint blending when 2 nearby bones with verified inv_mtx share significant weight
        // (NEVER blend Left-Leg with Right-Leg or Left-Arm with Right-Arm!)
        if (nvotes >= 2) {
            uint32_t ba = votes[0].first;
            uint32_t bb = votes[1].first;
            bool cross_leg = (is_left_leg_bone(ba) && is_right_leg_bone(bb)) ||
                             (is_right_leg_bone(ba) && is_left_leg_bone(bb));
            bool cross_arm = (is_arm_bone_side(ba, -1.0f) && is_arm_bone_side(bb, 1.0f)) ||
                             (is_arm_bone_side(ba, 1.0f) && is_arm_bone_side(bb, -1.0f));
            float wsum = votes[0].second + votes[1].second;
            float ratio_b = wsum > 1e-6f ? (votes[1].second / wsum) : 0.0f;
            if (!cross_leg && !cross_arm && ratio_b >= 0.28f &&
                orig.valid_inv_mtx.count(ba) && orig.valid_inv_mtx.count(bb) &&
                bone_dist(ba, bb) < 5.0f) {
                // Canonicalize 50/50 smooth joint pair order so PObj bucket packing stays ultra-tight (~20 PObjs)
                if (ba < bb) { v.bone_a = ba; v.bone_b = bb; }
                else         { v.bone_a = bb; v.bone_b = ba; }
                v.weight_q = 2;
            }
        }
    }

    // 4. 1-pass mesh-neighborhood smoothing: eliminate isolated single-vertex bone islands on limbs
    std::vector<std::vector<uint32_t>> adj(model.verts.size());
    for (const auto& t : model.tris) {
        adj[t.i0].push_back(t.i1); adj[t.i0].push_back(t.i2);
        adj[t.i1].push_back(t.i0); adj[t.i1].push_back(t.i2);
        adj[t.i2].push_back(t.i0); adj[t.i2].push_back(t.i1);
    }
    std::vector<uint32_t> orig_ba(model.verts.size());
    for (size_t i = 0; i < model.verts.size(); ++i) orig_ba[i] = model.verts[i].bone_a;
    for (size_t i = 0; i < model.verts.size(); ++i) {
        const auto& nb = adj[i];
        if (nb.size() < 4) continue;
        uint32_t self_b = orig_ba[i];
        size_t same = 0;
        uint32_t maj_b = self_b;
        size_t maj_cnt = 0;
        for (uint32_t ni : nb) {
            uint32_t b_n = orig_ba[ni];
            if (b_n == self_b) { same++; continue; }
            size_t cnt = 0;
            for (uint32_t nj : nb) if (orig_ba[nj] == b_n) cnt++;
            if (cnt > maj_cnt) { maj_cnt = cnt; maj_b = b_n; }
        }
        if (same == 0 && maj_cnt * 4 >= nb.size() * 3) {
            model.verts[i].bone_a = maj_b;
            model.verts[i].bone_b = 0;
            model.verts[i].weight_q = 4;
        }
    }

    // 5. Cross-leg seam guard: ZERO triangles may span directly between Left-Leg and Right-Leg bones!
    // Reassigns crotch / skirt-center / back-hair bridge vertices to Pelvis so legs split cleanly.
    if (pelvis_bone) {
        auto vert_has_lleg = [&](const ImpVertex& v) {
            return is_left_leg_bone(v.bone_a) || (v.weight_q < 4 && is_left_leg_bone(v.bone_b));
        };
        auto vert_has_rleg = [&](const ImpVertex& v) {
            return is_right_leg_bone(v.bone_a) || (v.weight_q < 4 && is_right_leg_bone(v.bone_b));
        };
        std::vector<uint8_t> to_pelvis(model.verts.size(), 0);
        for (const auto& t : model.tris) {
            uint32_t idx[3] = {t.i0, t.i1, t.i2};
            bool has_l = false, has_r = false;
            for (uint32_t vi : idx) {
                has_l |= vert_has_lleg(model.verts[vi]);
                has_r |= vert_has_rleg(model.verts[vi]);
            }
            if (has_l && has_r) {
                for (uint32_t vi : idx) {
                    if (vert_has_lleg(model.verts[vi]) || vert_has_rleg(model.verts[vi])) {
                        to_pelvis[vi] = 1;
                    }
                }
            }
        }
        for (size_t i = 0; i < model.verts.size(); ++i) {
            if (to_pelvis[i]) {
                model.verts[i].bone_a = pelvis_bone;
                model.verts[i].bone_b = 0;
                model.verts[i].weight_q = 4;
            }
        }
    }

    std::unordered_set<uint32_t> used_bones;
    for (const auto& v : model.verts) {
        used_bones.insert(v.bone_a);
        if (v.bone_b) used_bones.insert(v.bone_b);
    }
    out_bones_used = uint32_t(used_bones.size());
    return true;
}

// ------------------------------------------------------------ Append-Replace .dat Builder

struct DatBuilder {
    std::vector<uint8_t> data;  // Data block only (starts at file offset 0x20!)
    std::vector<uint32_t> relocs;
    std::unordered_set<uint32_t> reloc_set;

    uint32_t Align(uint32_t a) {
        uint32_t rem = uint32_t(data.size()) % a;
        if (rem) data.resize(data.size() + (a - rem), 0);
        return uint32_t(data.size());
    }
    uint32_t Alloc(size_t n, uint32_t align = 4) {
        uint32_t off = Align(align);
        data.resize(data.size() + n, 0);
        return off;
    }
    void PutU32(uint32_t off, uint32_t v) { std::memcpy(data.data() + off, &v, 4); }
    void PutF32(uint32_t off, float v) { std::memcpy(data.data() + off, &v, 4); }
    void PutPtr(uint32_t slot_off, uint32_t target_ptr) {
        PutU32(slot_off, target_ptr);
        if (target_ptr != 0 || slot_off == 0) {
            if (reloc_set.insert(slot_off).second) relocs.push_back(slot_off);
        }
    }
    void PutPtrAlways(uint32_t slot_off, uint32_t target_ptr) {
        PutU32(slot_off, target_ptr);
        if (reloc_set.insert(slot_off).second) relocs.push_back(slot_off);
    }
};

bool BuildModdedDat(const std::vector<uint8_t>& orig_raw, const OrigDatInfo& orig,
                    ImpModel& model, std::vector<uint8_t>& out_dat, std::string& err) {
    size_t orig_reloc_off = size_t(kHsdBias) + orig.data_sz;
    size_t orig_reloc_end = orig_reloc_off + size_t(orig.nreloc) * 4u;

    DatBuilder b;
    b.data.assign(orig_raw.begin() + kHsdBias, orig_raw.begin() + orig_reloc_off);
    b.relocs.resize(orig.nreloc);
    std::memcpy(b.relocs.data(), orig_raw.data() + orig_reloc_off, size_t(orig.nreloc) * 4u);
    b.reloc_set.reserve(b.relocs.size() * 2);
    for (uint32_t r : b.relocs) b.reloc_set.insert(r);

    // Group triangles by material
    std::map<int, std::vector<ImpTri>> mat_tris;
    for (const auto& t : model.tris) mat_tris[t.mat_idx].push_back(t);

    // Choose HD texture resolution budget (2048x2048 DXT1 = 2 MB for 1-material GLBs -> crisp anime & realistic faces!)
    int active_mats = int(mat_tris.size());
    int tex_dim = (active_mats == 1) ? 2048 : (active_mats <= 3 ? 1024 : (active_mats <= 6 ? 512 : 256));

    std::vector<uint32_t> dobj_ptrs;
    for (auto& [mi, tlist] : mat_tris) {
        if (tlist.empty()) continue;
        ImpMaterial& mat = model.mats[size_t(std::clamp(mi, 0, int(model.mats.size()) - 1))];

        // 1. Decode embedded texture or build solid color, then encode DXT1
        std::vector<uint8_t> rgba;
        int tw = tex_dim, th = tex_dim;
        bool decoded = false;
        if (!mat.encoded_tex.empty()) {
            decoded = br::jni::DecodeImageRgba(mat.encoded_tex.data(), mat.encoded_tex.size(), tex_dim, rgba);
        }
        if (!decoded) {
            tw = th = 64;
            BuildSolidRgba(mat.base_color, 64, rgba);
        }
        EncodeDxt1(rgba.data(), tw, th, mat.dxt1);

        // 2. Append DXT1 texture matching HSD_TObjLoadTexture (0x25D60..0x25DC1):
        //    - tex_hdr_ptr (0x24 bytes): 0x20 zero bytes for runtime D3DTexture header, followed at +0x20
        //      by a RELOCATED pointer to the 128-byte-aligned DXT1 pixel buffer!
        //    - tex_pix_ptr: 128-byte-aligned DXT1 blocks (HSD_Archive aligns data block to 128 bytes at 0x11C67).
        uint32_t tex_hdr_ptr = b.Alloc(0x24u, 4);
        uint32_t tex_pix_ptr = b.Alloc(mat.dxt1.size(), 128);
        std::memcpy(b.data.data() + tex_pix_ptr, mat.dxt1.data(), mat.dxt1.size());
        b.PutPtrAlways(tex_hdr_ptr + 0x20u, tex_pix_ptr);

        // 3. Append ImageDesc (0x20 bytes zero-padded)
        uint32_t img_desc_ptr = b.Alloc(0x20u, 4);
        b.PutPtrAlways(img_desc_ptr + 0x00u, tex_hdr_ptr);
        b.PutU32(img_desc_ptr + 0x04u, (uint32_t(th) << 16) | uint32_t(tw));
        b.PutU32(img_desc_ptr + 0x08u, 0x0Cu);  // D3DFMT_DXT1

        // 4. Clone template TObj (0x60 bytes zero-padded so +0x5C is cleanly 0) & point +0x4C to our ImageDesc
        uint32_t tobj_ptr = b.Alloc(0x60u, 4);
        std::memcpy(b.data.data() + tobj_ptr, orig_raw.data() + kHsdBias + orig.template_tobj, 0x5Cu);
        b.PutPtrAlways(tobj_ptr + 0x4Cu, img_desc_ptr);

        // 5. Append clean neutral white Material (0x18 bytes zero-padded)
        uint32_t mat_ptr = b.Alloc(0x18u, 4);
        b.PutU32(mat_ptr + 0x00u, 0xFF808080u);  // ambient
        b.PutU32(mat_ptr + 0x04u, 0xFFFFFFFFu);  // diffuse
        b.PutU32(mat_ptr + 0x08u, 0xFF404040u);  // specular
        b.PutF32(mat_ptr + 0x0Cu, 1.0f);         // alpha
        b.PutF32(mat_ptr + 0x10u, 32.0f);        // shininess

        // 6. Append MObj (0x18 bytes! +0x14 MUST be 0 = null HSD_PEDesc so alpha/Z tests never discard fragments!)
        uint32_t mobj_ptr = b.Alloc(0x18u, 4);
        b.PutU32(mobj_ptr + 0x00u, 0u);
        b.PutU32(mobj_ptr + 0x04u, orig.template_mobj_rm);
        b.PutPtrAlways(mobj_ptr + 0x08u, tobj_ptr);
        b.PutPtrAlways(mobj_ptr + 0x0Cu, mat_ptr);
        b.PutU32(mobj_ptr + 0x10u, 0u);
        b.PutU32(mobj_ptr + 0x14u, 0u);

        // 7. Sort triangles by primary bone (and secondary bone) for tight <=10-envelope PObj packing
        struct EnvKey {
            uint32_t a = 0, b = 0;
            uint8_t q = 4;  // 4=100%, 3=75/25, 2=50/50
            bool operator==(const EnvKey& o) const { return a == o.a && b == o.b && q == o.q; }
        };
        struct EnvKeyHash {
            size_t operator()(const EnvKey& k) const {
                uint64_t h = (uint64_t(k.a) << 32) ^ (uint64_t(k.b) << 3) ^ uint64_t(k.q);
                return size_t(h ^ (h >> 33));
            }
        };
        auto vert_env = [&](uint32_t vi) -> EnvKey {
            const auto& v = model.verts[vi];
            return {v.bone_a, v.weight_q < 4 ? v.bone_b : 0u, v.weight_q};
        };

        std::sort(tlist.begin(), tlist.end(), [&](const ImpTri& a, const ImpTri& b_t) {
            const auto& va = model.verts[a.i0];
            const auto& vb = model.verts[b_t.i0];
            if (va.bone_a != vb.bone_a) return va.bone_a < vb.bone_a;
            if (va.bone_b != vb.bone_b) return va.bone_b < vb.bone_b;
            return va.weight_q > vb.weight_q;
        });

        struct PobjBucket {
            std::vector<EnvKey> envs;
            std::unordered_map<EnvKey, uint32_t, EnvKeyHash> env_slot;
            std::vector<ImpTri> tris;
        };
        std::vector<PobjBucket> buckets;
        for (const auto& t : tlist) {
            EnvKey e0 = vert_env(t.i0), e1 = vert_env(t.i1), e2 = vert_env(t.i2);
            int best_idx = -1;
            uint32_t best_add = 99;
            for (int bi = int(buckets.size()) - 1; bi >= 0; --bi) {
                const auto& bk = buckets[size_t(bi)];
                if (bk.tris.size() >= 2000) continue;
                uint32_t add = 0;
                if (!bk.env_slot.count(e0)) add++;
                if (!(e1 == e0) && !bk.env_slot.count(e1)) add++;
                if (!(e2 == e0) && !(e2 == e1) && !bk.env_slot.count(e2)) add++;
                if (bk.envs.size() + add <= kMaxBonesPerPobj && add < best_add) {
                    best_add = add;
                    best_idx = bi;
                    if (add == 0) break;
                }
            }
            if (best_idx < 0) {
                best_idx = int(buckets.size());
                buckets.emplace_back();
            }
            auto& bk = buckets[size_t(best_idx)];
            for (const EnvKey& ek : {e0, e1, e2}) {
                if (!bk.env_slot.count(ek)) {
                    uint32_t slot = uint32_t(bk.envs.size());
                    bk.env_slot[ek] = slot;
                    bk.envs.push_back(ek);
                }
            }
            bk.tris.push_back(t);
        }

        // Emit PObjs for this material
        std::vector<uint32_t> pobj_ptrs;
        for (const auto& bk : buckets) {
            // 7a. Envelopes: 1-bone [{a, 1.0f}, {0, 0}] or 2-bone [{a, wA}, {b, wB}, {0, 0}]
            std::vector<uint32_t> env_entries;
            for (const EnvKey& ek : bk.envs) {
                if (ek.q == 4 || ek.b == 0) {
                    uint32_t ep = b.Alloc(16u, 4);
                    b.PutPtrAlways(ep + 0u, ek.a);
                    b.PutF32(ep + 4u, 1.0f);
                    b.PutU32(ep + 8u, 0u);
                    b.PutF32(ep + 12u, 0.0f);
                    env_entries.push_back(ep);
                } else {
                    float wA = (ek.q == 2) ? 0.5f : 0.75f;
                    float wB = 1.0f - wA;
                    uint32_t ep = b.Alloc(24u, 4);
                    b.PutPtrAlways(ep + 0u, ek.a);
                    b.PutF32(ep + 4u, wA);
                    b.PutPtrAlways(ep + 8u, ek.b);
                    b.PutF32(ep + 12u, wB);
                    b.PutU32(ep + 16u, 0u);
                    b.PutF32(ep + 20u, 0.0f);
                    env_entries.push_back(ep);
                }
            }
            uint32_t env_arr_ptr = b.Alloc((env_entries.size() + 1) * 4u, 4);
            for (size_t i = 0; i < env_entries.size(); ++i) {
                b.PutPtrAlways(env_arr_ptr + uint32_t(i * 4), env_entries[i]);
            }
            b.PutU32(env_arr_ptr + uint32_t(env_entries.size() * 4), 0u);

            // 7b. Vertex buffer (32-byte zero header + total_tris * 3 * 36 bytes)
            //     - 1-bone envelope (w == 1.0): bone-local space (inv_world_mtx[bone_a] * pos)
            //     - 2-bone envelope (w < 1.0):  bind-pose world space (0x1D586 multiplies mtx * inv_mtx)
            uint32_t total_verts = uint32_t(bk.tris.size()) * 3u;
            uint32_t vb_ptr = b.Alloc(0x20u + size_t(total_verts) * 36u, 16);
            uint32_t vcur = vb_ptr + 0x20u;
            for (const auto& t : bk.tris) {
                for (uint32_t vi : {t.i0, t.i1, t.i2}) {
                    const auto& v = model.verts[vi];
                    EnvKey ek = vert_env(vi);
                    uint32_t slot = bk.env_slot.at(ek);
                    Vec3 lp = v.pos;
                    Vec3 ln = v.nrm;
                    if (ek.q == 4 || ek.b == 0) {
                        auto inv_it = orig.inv_world_mtx.find(ek.a);
                        if (inv_it != orig.inv_world_mtx.end()) {
                            lp = XformPt(inv_it->second, v.pos);
                            ln = XformDir(inv_it->second, v.nrm);
                        }
                    }
                    float vbuf[9] = {lp.x, lp.y, lp.z, float(slot * 3u), ln.x, ln.y, ln.z, v.uv.x, v.uv.y};
                    std::memcpy(b.data.data() + vcur, vbuf, 36u);
                    vcur += 36u;
                }
            }

            // 7c. Strip descriptors right after VB: nstrips x 0x2C bytes, D3DPT_TRIANGLELIST (5)
            uint32_t nstrips = (uint32_t(bk.tris.size()) + kMaxTrisPerStrip - 1u) / kMaxTrisPerStrip;
            uint32_t disp_ptr = b.Alloc(size_t(nstrips) * 0x2Cu, 4);
            for (uint32_t si = 0; si < nstrips; ++si) {
                uint32_t t_start = si * kMaxTrisPerStrip;
                uint32_t t_cnt = std::min(kMaxTrisPerStrip, uint32_t(bk.tris.size()) - t_start);
                uint32_t v_cnt = t_cnt * 3u;
                uint32_t so = disp_ptr + si * 0x2Cu;
                b.PutU32(so + 0x20u, (v_cnt << 16) | (36u << 8));
                b.PutU32(so + 0x24u, (t_cnt << 16) | 5u);  // 5 = D3DPT_TRIANGLELIST
                b.PutPtrAlways(so + 0x28u, vb_ptr);
            }

            // 7d. PObj (0x18 bytes; 0x2002 = double-sided so CW/CCW Sketchfab winding never culls away!)
            uint32_t pobj_ptr = b.Alloc(0x18u, 4);
            b.PutU32(pobj_ptr + 0x00u, 0u);
            b.PutU32(pobj_ptr + 0x04u, 0u);  // linked below
            b.PutPtrAlways(pobj_ptr + 0x08u, orig.template_vdesc);
            b.PutU32(pobj_ptr + 0x0Cu, (nstrips << 16) | 0x2002u);
            b.PutPtrAlways(pobj_ptr + 0x10u, disp_ptr);
            b.PutPtrAlways(pobj_ptr + 0x14u, env_arr_ptr);
            pobj_ptrs.push_back(pobj_ptr);
        }
        for (size_t i = 0; i + 1 < pobj_ptrs.size(); ++i) {
            b.PutPtrAlways(pobj_ptrs[i] + 0x04u, pobj_ptrs[i + 1]);
        }

        // 8. Append DObj (0x10 bytes)
        uint32_t dobj_ptr = b.Alloc(0x10u, 4);
        b.PutU32(dobj_ptr + 0x00u, 0u);
        b.PutU32(dobj_ptr + 0x04u, 0u);  // linked below
        b.PutPtrAlways(dobj_ptr + 0x08u, mobj_ptr);
        b.PutPtrAlways(dobj_ptr + 0x0Cu, pobj_ptrs[0]);
        dobj_ptrs.push_back(dobj_ptr);
    }

    if (dobj_ptrs.empty()) { err = "No drawable meshes generated"; return false; }
    for (size_t i = 0; i + 1 < dobj_ptrs.size(); ++i) {
        b.PutPtrAlways(dobj_ptrs[i] + 0x04u, dobj_ptrs[i + 1]);
    }

    // Clear original DObjs on all non-root JObjs (and remove their reloc slots so 0 is never relocated!).
    for (uint32_t jptr : orig.jobjs_with_dobj) {
        if (jptr != orig.root_jobj) {
            uint32_t slot = jptr + 0x10u;
            b.PutU32(slot, 0u);
            if (b.reloc_set.erase(slot)) {
                b.relocs.erase(std::remove(b.relocs.begin(), b.relocs.end(), slot), b.relocs.end());
            }
        }
    }
    // CRITICAL (verified from default.xbe 0x6DB00 / 0x6DC0E / 0x6DE37 / 0x6DF36):
    // Bloody Roar Extreme reserves DObj[0] on root_jobj as the fighter's shadow volume!
    // During the main render pass (0x6DC0E), the game calls HSD_DObjSetFlags(DObj[0], DOBJ_HIDDEN)
    // and only displays DObj[1..N]. During the shadow pass (0x6DE37), it displays ONLY DObj[0].
    // Therefore we MUST preserve original DObj[0] at root_jobj->dobj and link DObj[0]->next
    // to our custom dobj_ptrs[0] (so our custom model sits at DObj[1..N] and gets rendered with full texture,
    // while keeping a lightweight floor shadow!).
    uint32_t orig_dobj0 = ReadU32(orig_raw, kHsdBias + orig.root_jobj + 0x10u);
    if (orig_dobj0 != 0 && orig_dobj0 + 0x10u <= orig.data_sz) {
        b.PutPtrAlways(orig_dobj0 + 0x04u, dobj_ptrs[0]);
    } else {
        uint32_t dummy_shadow = b.Alloc(0x10u, 4);
        b.PutPtrAlways(dummy_shadow + 0x04u, dobj_ptrs[0]);
        b.PutPtrAlways(orig.root_jobj + 0x10u, dummy_shadow);
    }
    std::sort(b.relocs.begin(), b.relocs.end());

    // Assemble final HSD .dat file: [0x20 header] + [data] + [relocs] + [original footer]
    b.Align(4);
    uint32_t new_data_sz = uint32_t(b.data.size());
    uint32_t new_nreloc = uint32_t(b.relocs.size());
    size_t footer_sz = orig_raw.size() - orig_reloc_end;
    uint32_t new_file_sz = uint32_t(kHsdBias + new_data_sz + size_t(new_nreloc) * 4u + footer_sz);

    out_dat.resize(new_file_sz, 0);
    std::memcpy(out_dat.data(), orig_raw.data(), kHsdBias);
    std::memcpy(out_dat.data() + 0, &new_file_sz, 4);
    std::memcpy(out_dat.data() + 4, &new_data_sz, 4);
    std::memcpy(out_dat.data() + 8, &new_nreloc, 4);
    std::memcpy(out_dat.data() + kHsdBias, b.data.data(), b.data.size());
    std::memcpy(out_dat.data() + kHsdBias + new_data_sz, b.relocs.data(), size_t(new_nreloc) * 4u);
    std::memcpy(out_dat.data() + kHsdBias + new_data_sz + size_t(new_nreloc) * 4u,
                orig_raw.data() + orig_reloc_end, footer_sz);
    return true;
}

bool LoadOriginalFromIso(const std::string& rel_path, std::vector<uint8_t>& out, std::string& err) {
    if (const kernel::Disc* disc = kernel::MountedDisc()) {
        if (disc->Load(rel_path, out)) return true;
        err = "File not found in mounted ISO: " + rel_path;
        return false;
    }
    // Fallback: open active ISO directly if game hasn't mounted yet
    std::string iso = br::storage::ActiveIsoPath();
    if (iso.empty()) {
        std::error_code ec;
        for (const auto& e : fs::directory_iterator(br::storage::Paths().project_dir, ec)) {
            if (!e.is_regular_file(ec)) continue;
            std::string ext = e.path().extension().string();
            std::transform(ext.begin(), ext.end(), ext.begin(), [](unsigned char c) { return char(std::tolower(c)); });
            if (ext == ".iso" || ext == ".xiso") { iso = e.path().string(); break; }
        }
    }
    if (iso.empty()) { err = "Bloody Roar ISO not mounted/found"; return false; }
    kernel::Disc tmp;
    if (!tmp.Open(iso, err)) return false;
    if (!tmp.Load(rel_path, out)) { err = "File not found in ISO: " + rel_path; return false; }
    return true;
}

bool ReadHostFile(const std::string& path, std::vector<uint8_t>& out, std::string& err) {
    std::ifstream f(path, std::ios::binary | std::ios::ate);
    if (!f) { err = "Cannot open model file: " + path; return false; }
    std::streamsize sz = f.tellg();
    if (sz <= 0 || sz > 128 * 1024 * 1024) { err = "Model file empty or larger than 128 MB"; return false; }
    f.seekg(0);
    out.resize(size_t(sz));
    if (!f.read(reinterpret_cast<char*>(out.data()), sz)) { err = "Failed reading model file"; return false; }
    return true;
}

std::string LowerAscii(std::string s) {
    for (char& c : s) c = char(std::tolower(static_cast<unsigned char>(c)));
    return s;
}

// Rebuilds an Eighting .fpk archive replacing the entry whose name matches target_entry_name
// (e.g. "hr/yug/0000.dat") with new_payload stored uncompressed (comp_size == uncomp_size),
// while keeping every other entry (Beast .dat, .jcv, etc.) byte-for-byte intact.
bool RebuildFpkWithReplacedEntry(const std::vector<uint8_t>& orig_fpk,
                                 const std::string& target_entry_name,
                                 const std::vector<uint8_t>& new_payload,
                                 std::vector<uint8_t>& out_fpk,
                                 std::string& err) {
    if (orig_fpk.size() < 16) { err = "Original FPK too small"; return false; }
    uint32_t u0 = ReadU32(orig_fpk, 0);
    uint32_t nfiles = ReadU32(orig_fpk, 4);
    uint32_t hdr_sz = ReadU32(orig_fpk, 8);
    if (nfiles == 0 || nfiles > 1024 || hdr_sz < 16 || size_t(hdr_sz) + size_t(nfiles) * 32u > orig_fpk.size()) {
        err = "Invalid FPK header";
        return false;
    }

    struct FpkEntry {
        uint8_t name_bytes[20];
        std::string name;
        uint32_t orig_off = 0;
        uint32_t comp_sz = 0;
        uint32_t uncomp_sz = 0;
        bool replaced = false;
    };
    std::vector<FpkEntry> entries(nfiles);
    std::string want = LowerAscii(target_entry_name);
    bool found = false;

    for (uint32_t i = 0; i < nfiles; ++i) {
        size_t eo = size_t(hdr_sz) + size_t(i) * 32u;
        auto& e = entries[i];
        std::memcpy(e.name_bytes, orig_fpk.data() + eo, 20);
        size_t nlen = 0;
        while (nlen < 20 && e.name_bytes[nlen] != 0) ++nlen;
        e.name.assign(reinterpret_cast<const char*>(e.name_bytes), nlen);
        e.orig_off = ReadU32(orig_fpk, eo + 20);
        e.comp_sz = ReadU32(orig_fpk, eo + 24);
        e.uncomp_sz = ReadU32(orig_fpk, eo + 28);
        if (LowerAscii(e.name) == want) {
            e.replaced = true;
            found = true;
        }
        if (!e.replaced && size_t(e.orig_off) + size_t(e.comp_sz) > orig_fpk.size()) {
            err = "Original FPK entry out of bounds";
            return false;
        }
    }
    if (!found) {
        err = "Entry not found inside FPK: " + target_entry_name;
        return false;
    }

    auto align16 = [](size_t v) -> size_t { return (v + 15u) & ~size_t(15u); };
    size_t table_end = align16(size_t(hdr_sz) + size_t(nfiles) * 32u);

    // Compute new offsets (16-byte aligned, matching original Eighting FPK layout)
    std::vector<uint32_t> new_offs(nfiles);
    size_t cur = table_end;
    for (uint32_t i = 0; i < nfiles; ++i) {
        cur = align16(cur);
        new_offs[i] = uint32_t(cur);
        cur += entries[i].replaced ? new_payload.size() : size_t(entries[i].comp_sz);
    }
    size_t total_sz = align16(cur);

    out_fpk.assign(total_sz, 0);
    uint32_t total_u32 = uint32_t(total_sz);
    std::memcpy(out_fpk.data() + 0, &u0, 4);
    std::memcpy(out_fpk.data() + 4, &nfiles, 4);
    std::memcpy(out_fpk.data() + 8, &hdr_sz, 4);
    std::memcpy(out_fpk.data() + 12, &total_u32, 4);

    for (uint32_t i = 0; i < nfiles; ++i) {
        const auto& e = entries[i];
        size_t eo = size_t(hdr_sz) + size_t(i) * 32u;
        std::memcpy(out_fpk.data() + eo, e.name_bytes, 20);
        uint32_t off = new_offs[i];
        uint32_t csz = e.replaced ? uint32_t(new_payload.size()) : e.comp_sz;
        uint32_t usz = e.replaced ? uint32_t(new_payload.size()) : e.uncomp_sz;
        std::memcpy(out_fpk.data() + eo + 20, &off, 4);
        std::memcpy(out_fpk.data() + eo + 24, &csz, 4);
        std::memcpy(out_fpk.data() + eo + 28, &usz, 4);
        if (e.replaced) {
            std::memcpy(out_fpk.data() + off, new_payload.data(), new_payload.size());
        } else {
            std::memcpy(out_fpk.data() + off, orig_fpk.data() + e.orig_off, e.comp_sz);
        }
    }
    return true;
}

}  // namespace

ImportResult ImportHumanModel(const std::string& model_path, const ImportOptions& opts) {
    ImportResult res;
    if (opts.char_code.size() != 3) {
        res.message = "Invalid character code";
        return res;
    }
    std::vector<uint8_t> raw_model;
    if (!ReadHostFile(model_path, raw_model, res.message)) return res;

    ImpModel model;
    bool is_glb = raw_model.size() >= 4 && std::memcmp(raw_model.data(), "glTF", 4) == 0;
    bool parsed = is_glb ? LoadGlb(raw_model, model, res.message) : LoadObj(raw_model, model, res.message);
    if (!parsed) return res;

    DecimateIfTooHeavy(model);

    struct TargetSlot {
        std::string dat_name;
        std::string fpk_name;
    };
    std::vector<TargetSlot> targets;
    if (opts.costume_slot == 0) targets = {{"0000.dat", opts.char_code + "0000.fpk"}};
    else if (opts.costume_slot == 1) targets = {{"0100.dat", opts.char_code + "0100.fpk"}};
    else targets = {{"0000.dat", opts.char_code + "0000.fpk"}, {"0100.dat", opts.char_code + "0100.fpk"}};

    uint32_t bones_used = 0;
    for (const auto& tgt : targets) {
        std::string iso_dat = "chr\\" + opts.char_code + "\\" + tgt.dat_name;
        std::vector<uint8_t> orig_raw;
        if (!LoadOriginalFromIso(iso_dat, orig_raw, res.message)) return res;

        OrigDatInfo orig;
        if (!ParseOriginalDat(orig_raw, orig, res.message)) return res;

        ImpModel working = model;
        if (!AutoScaleAndRig(working, orig, opts, bones_used, res.message)) return res;

        std::vector<uint8_t> mod_dat;
        if (!BuildModdedDat(orig_raw, orig, working, mod_dat, res.message)) return res;

        // 1. Repack fpack/chr/<char><slot>.fpk — this is the actual archive Bloody Roar loads at runtime!
        std::string iso_fpk = "fpack\\chr\\" + tgt.fpk_name;
        std::vector<uint8_t> orig_fpk;
        if (!LoadOriginalFromIso(iso_fpk, orig_fpk, res.message)) return res;

        std::string fpk_entry = "hr/" + opts.char_code + "/" + tgt.dat_name;
        std::vector<uint8_t> mod_fpk;
        if (!RebuildFpkWithReplacedEntry(orig_fpk, fpk_entry, mod_dat, mod_fpk, res.message)) return res;

        std::error_code ec;
        fs::path fpk_dir = br::storage::Paths().mods_dir / "fpack" / "chr";
        fs::create_directories(fpk_dir, ec);
        fs::path fpk_file = fpk_dir / tgt.fpk_name;
        {
            std::ofstream out(fpk_file, std::ios::binary | std::ios::trunc);
            if (!out) {
                res.message = "Failed writing mod FPK: " + fpk_file.string();
                return res;
            }
            out.write(reinterpret_cast<const char*>(mod_fpk.data()), std::streamsize(mod_fpk.size()));
            if (!out) {
                res.message = "Write error saving: " + fpk_file.string();
                return res;
            }
        }

        // 2. Also write loose chr/<char>/<slot>.dat as fallback
        fs::path dat_dir = br::storage::Paths().mods_dir / "chr" / opts.char_code;
        fs::create_directories(dat_dir, ec);
        fs::path dat_file = dat_dir / tgt.dat_name;
        {
            std::ofstream out(dat_file, std::ios::binary | std::ios::trunc);
            if (out) out.write(reinterpret_cast<const char*>(mod_dat.data()), std::streamsize(mod_dat.size()));
        }

        LOGR("modloader: installed human 3D mod %s (%zu bytes, %zu tris, %u bones)",
             fpk_file.string().c_str(), mod_fpk.size(), working.tris.size(), bones_used);
    }

    res.ok = true;
    res.vertices = uint32_t(model.verts.size());
    res.triangles = uint32_t(model.tris.size());
    res.materials = uint32_t(model.mats.size());
    res.bones_used = bones_used;
    char buf[180];
    std::snprintf(buf, sizeof(buf), "OK (%s)! %u tris, %u bones -> restart match to apply",
                  opts.manual_rig ? "Manual Rig" : "Auto-Rig",
                  res.triangles, res.bones_used);
    res.message = buf;
    return res;
}

bool ResetHumanModel(const std::string& char_code, int costume_slot) {
    fs::path dat_dir = br::storage::Paths().mods_dir / "chr" / char_code;
    fs::path fpk_dir = br::storage::Paths().mods_dir / "fpack" / "chr";
    std::error_code ec;
    bool removed = false;
    if (costume_slot == 0 || costume_slot == 2) {
        removed |= fs::remove(fpk_dir / (char_code + "0000.fpk"), ec);
        removed |= fs::remove(dat_dir / "0000.dat", ec);
    }
    if (costume_slot == 1 || costume_slot == 2) {
        removed |= fs::remove(fpk_dir / (char_code + "0100.fpk"), ec);
        removed |= fs::remove(dat_dir / "0100.dat", ec);
    }
    return removed;
}

bool ResetAllHumanModels() {
    std::error_code ec;
    bool a = fs::remove_all(br::storage::Paths().mods_dir / "fpack" / "chr", ec) > 0;
    bool b = fs::remove_all(br::storage::Paths().mods_dir / "chr", ec) > 0;
    return a || b;
}

bool HasHumanMod(const std::string& char_code, int costume_slot) {
    fs::path fpk_dir = br::storage::Paths().mods_dir / "fpack" / "chr";
    std::error_code ec;
    if (costume_slot == 0) return fs::is_regular_file(fpk_dir / (char_code + "0000.fpk"), ec);
    if (costume_slot == 1) return fs::is_regular_file(fpk_dir / (char_code + "0100.fpk"), ec);
    return fs::is_regular_file(fpk_dir / (char_code + "0000.fpk"), ec) ||
           fs::is_regular_file(fpk_dir / (char_code + "0100.fpk"), ec);
}

}  // namespace br::mods
