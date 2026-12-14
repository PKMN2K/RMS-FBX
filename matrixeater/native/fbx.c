// JNI adapter for the read-only preview. One worker owns a scene for its lifetime.
#include <jni.h>
#include <math.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include "ufbx/ufbx.h"

#define API(name) Java_com_matrixeater_fbx_NativeFbx_##name
#define MAX_TRIANGLES 2000000u
#define LIMIT_BYTES (512u * 1024u * 1024u)

typedef struct {
    uint32_t corners[3];
    int material;
} Triangle;

typedef struct {
    uint32_t node, first, end;
} Part;

typedef struct {
    ufbx_scene *scene;
    Triangle *triangles;
    Part *parts;
    uint32_t ntri, nparts, nbones;
} Model;

static void fail(JNIEnv *env, const char *message) {
    if ((*env)->ExceptionCheck(env)) return;
    jclass type = (*env)->FindClass(env, "java/io/IOException");
    if (type) (*env)->ThrowNew(env, type, message);
}

static void destroy(Model *model) {
    if (!model) return;
    if (model->scene) ufbx_free_scene(model->scene);
    free(model->parts);
    free(model->triangles);
    free(model);
}

static jbyteArray bytes(JNIEnv *env, const void *data, size_t size) {
    if (!data || !size || size > 64u * 1024u * 1024u) return NULL;
    jbyteArray array = (*env)->NewByteArray(env, (jsize)size);
    if (array) (*env)->SetByteArrayRegion(env, array, 0, (jsize)size, data);
    return array;
}

static ufbx_texture *base_texture(ufbx_material *mat) {
    ufbx_texture *tex = mat->pbr.base_color.texture;
    if (!tex) tex = mat->fbx.diffuse_color.texture;
    if (tex && tex->file_textures.count) tex = tex->file_textures.data[0];
    return tex;
}

// Triangulate once. Reuse the polygon corner indices across poses (including UV seams).
static const char *index_scene(Model *model) {
    ufbx_scene *s = model->scene;
    size_t count = 0, max_face = 0;
    if (s->nodes.count > 200000 || s->materials.count > 32768 || s->anim_stacks.count > 8192)
        return "Too many nodes, materials or animation tracks for a preview.";
    for (size_t i = 0; i < s->nodes.count; i++) {
        ufbx_node *node = s->nodes.data[i];
        if (node->bone) model->nbones++;
        ufbx_mesh *mesh = node->mesh;
        if (!mesh || !mesh->num_triangles) continue;
        if (mesh->num_triangles > MAX_TRIANGLES - count)
            return "Model exceeds the preview limit of two million triangles.";
        count += mesh->num_triangles;
        if (mesh->max_face_triangles > max_face) max_face = mesh->max_face_triangles;
    }
    if (!count) return "No polygon meshes found in the FBX file.";
    model->parts = calloc(s->nodes.count, sizeof(Part));
    model->triangles = calloc(count, sizeof(Triangle));
    uint32_t *tmp = calloc(3 * max_face, sizeof(uint32_t));
    if (!tmp || !model->parts || !model->triangles) {
        free(tmp);
        return "Not enough memory to prepare this model.";
    }
    for (size_t i = 0; i < s->nodes.count; i++) {
        ufbx_node *node = s->nodes.data[i];
        ufbx_mesh *mesh = node->mesh;
        if (!mesh || !mesh->num_triangles) continue;
        Part *part = &model->parts[model->nparts++];
        part->node = (uint32_t)i;
        part->first = model->ntri;
        for (size_t f = 0; f < mesh->faces.count; f++) {
            ufbx_face face = mesh->faces.data[f];
            if (face.num_indices < 3) continue;
            uint32_t num = ufbx_triangulate_face(tmp, max_face * 3, mesh, face);
            if (num > count - model->ntri || num > max_face) {
                free(tmp);
                return "Invalid polygon triangulation.";
            }
            uint32_t slot = f < mesh->face_material.count ? mesh->face_material.data[f] : 0;
            int material = slot < node->materials.count ? (int)node->materials.data[slot]->typed_id : -1;
            for (uint32_t t = 0; t < num; t++) {
                Triangle *tri = &model->triangles[model->ntri++];
                memcpy(tri->corners, tmp + 3 * t, sizeof(tri->corners));
                tri->material = material;
            }
        }
        part->end = model->ntri;
    }
    free(tmp);
    return model->ntri ? NULL : "No triangles found in the FBX file.";
}

JNIEXPORT jlong JNICALL API(open)(JNIEnv *env, jclass cls, jbyteArray path, jintArray counts) {
    if ((*env)->GetArrayLength(env, counts) != 5) { fail(env, "Invalid scene descriptor."); return 0; }
    Model *model = calloc(1, sizeof(Model));
    if (!model) { fail(env, "Insufficient memory."); return 0; }
    ufbx_load_opts opts = {0};
    opts.target_axes = ufbx_axes_right_handed_y_up;
    opts.generate_missing_normals = true;
    opts.evaluate_skinning = true;
    opts.clean_skin_weights = true;
    opts.use_blender_pbr_material = true;
    opts.node_depth_limit = 512;
    opts.load_external_files = false;
    opts.temp_allocator.memory_limit = opts.result_allocator.memory_limit = LIMIT_BYTES;
    ufbx_error error;
    jsize length = (*env)->GetArrayLength(env, path);
    jbyte *raw = (*env)->GetByteArrayElements(env, path, NULL);
    if (!raw) { destroy(model); return 0; }
    model->scene = ufbx_load_file_len((const char *)raw, length, &opts, &error);
    (*env)->ReleaseByteArrayElements(env, path, raw, JNI_ABORT);
    ufbx_scene *s = model->scene;
    const char *reason = !s ? error.description.data :
        s->metadata.file_format != UFBX_FILE_FORMAT_FBX ? "Expected an FBX document." : index_scene(model);
    if (reason) {
        fail(env, reason);
        destroy(model);
        return 0;
    }
    jint values[] = { (jint)model->ntri, (jint)model->nparts, (jint)model->nbones,
                      (jint)s->materials.count, (jint)s->anim_stacks.count };
    (*env)->SetIntArrayRegion(env, counts, 0, 5, values);
    return (jlong)(intptr_t)model;
}

JNIEXPORT void JNICALL API(close)(JNIEnv *env, jclass cls, jlong handle) {
    destroy((Model *)(intptr_t)handle);
}

// Return raw UTF-8. FBX paths and names may contain characters outside the BMP.
JNIEXPORT jbyteArray JNICALL API(label)(JNIEnv *env, jclass cls, jlong handle, jint kind, jint i) {
    Model *m = (Model *)(intptr_t)handle;
    ufbx_scene *s = m->scene;
    ufbx_string str = {0};
    if (kind == 0 && (uint32_t)i < m->nparts)
        str = s->nodes.data[m->parts[i].node]->name;
    if (kind == 1 && (uint32_t)i < s->anim_stacks.count)
        str = s->anim_stacks.data[i]->name;
    if (kind == 2 && (uint32_t)i < s->textures.count) {
        ufbx_texture *texture = s->textures.data[i];
        str = texture->relative_filename.length ? texture->relative_filename : texture->absolute_filename;
    }
    return bytes(env, str.data, str.length);
}

JNIEXPORT jbyteArray JNICALL API(embedded)(JNIEnv *env, jclass cls, jlong handle, jint i) {
    ufbx_scene *s = ((Model *)(intptr_t)handle)->scene;
    if ((uint32_t)i >= s->textures.count) return NULL;
    ufbx_blob content = s->textures.data[i]->content;
    return bytes(env, content.data, content.size);
}

JNIEXPORT void JNICALL API(interval)(JNIEnv *env, jclass cls, jlong handle, jint i, jdoubleArray times) {
    ufbx_scene *s = ((Model *)(intptr_t)handle)->scene;
    if ((uint32_t)i >= s->anim_stacks.count) { fail(env, "Invalid clip."); return; }
    ufbx_anim_stack *stack = s->anim_stacks.data[i];
    jdouble span[] = { stack->time_begin, stack->time_end };
    (*env)->SetDoubleArrayRegion(env, times, 0, 2, span);
}

static int channel(double linear) {
    if (!(linear > 0)) return 0;
    if (linear >= 1.0) return 255;
    return (int)(pow(linear, 1.0 / 2.2) * 255.0 + 0.5);
}

JNIEXPORT void JNICALL API(material)(JNIEnv *env, jclass cls, jlong handle, jint i, jintArray data) {
    ufbx_scene *s = ((Model *)(intptr_t)handle)->scene;
    if ((uint32_t)i >= s->materials.count) { fail(env, "Invalid material."); return; }
    ufbx_material *mat = s->materials.data[i];
    ufbx_material_map base = mat->pbr.base_color;
    if (!base.has_value) base = mat->fbx.diffuse_color;
    ufbx_vec3 c = base.value_vec3;
    int rgb = base.has_value ? (channel(c.x) << 16) | (channel(c.y) << 8) | channel(c.z) : 0xbcc9d6;
    ufbx_texture *texture = base_texture(mat);
    jint values[] = { rgb, texture ? (jint)texture->typed_id : -1 };
    (*env)->SetIntArrayRegion(env, data, 0, 2, values);
}

JNIEXPORT void JNICALL API(layout)(JNIEnv *env, jclass cls, jlong handle, jintArray groups, jfloatArray uv) {
    Model *m = (Model *)(intptr_t)handle;
    if ((*env)->GetArrayLength(env, groups) != (jsize)(m->ntri * 2) ||
        (*env)->GetArrayLength(env, uv) != (jsize)(m->ntri * 6)) {
        fail(env, "Invalid geometry buffers."); return;
    }
    jint *out = (*env)->GetIntArrayElements(env, groups, NULL);
    if (!out) return;
    jfloat *tex = (*env)->GetFloatArrayElements(env, uv, NULL);
    if (!tex) { (*env)->ReleaseIntArrayElements(env, groups, out, JNI_ABORT); return; }
    for (uint32_t p = 0; p < m->nparts; p++) {
        Part part = m->parts[p];
        ufbx_mesh *mesh = m->scene->nodes.data[part.node]->mesh;
        for (uint32_t t = part.first; t < part.end; t++) {
            Triangle tri = m->triangles[t];
            out[t * 2] = (int)p;
            out[t * 2 + 1] = tri.material;
            if (!mesh->vertex_uv.exists) continue;
            for (int v = 0; v < 3; v++) {
                ufbx_vec2 st = ufbx_get_vertex_vec2(&mesh->vertex_uv, tri.corners[v]);
                tex[t * 6 + v * 2] = (float)st.x;
                tex[t * 6 + v * 2 + 1] = (float)(1.0 - st.y);
            }
        }
    }
    (*env)->ReleaseFloatArrayElements(env, uv, tex, 0);
    (*env)->ReleaseIntArrayElements(env, groups, out, 0);
}

static void put3(jfloat *dst, ufbx_vec3 v) {
    dst[0] = (float)v.x; dst[1] = (float)v.y; dst[2] = (float)v.z;
}

JNIEXPORT void JNICALL API(pose)(JNIEnv *env, jclass cls, jlong handle, jint clip, jdouble time, jfloatArray buffer) {
    Model *m = (Model *)(intptr_t)handle;
    ufbx_scene *s = m->scene;
    if ((*env)->GetArrayLength(env, buffer) != (jsize)(18 * m->ntri + 6 * m->nbones)) {
        fail(env, "Invalid pose buffer."); return;
    }
    if (clip >= 0) {
        if ((uint32_t)clip >= s->anim_stacks.count || !isfinite(time)) { fail(env, "Invalid time or clip."); return; }
        ufbx_evaluate_opts opts = {0};
        opts.evaluate_skinning = true;
        opts.temp_allocator.memory_limit = opts.result_allocator.memory_limit = LIMIT_BYTES;
        ufbx_error error;
        s = ufbx_evaluate_scene(m->scene, s->anim_stacks.data[clip]->anim, time, &opts, &error);
        if (!s) { fail(env, error.description.data); return; }
    }
    jfloat *output = (*env)->GetFloatArrayElements(env, buffer, NULL);
    if (output) {
        for (uint32_t p = 0; p < m->nparts; p++) {
            Part part = m->parts[p];
            ufbx_node *node = s->nodes.data[part.node];
            ufbx_mesh *mesh = node->mesh;
            ufbx_matrix normal = ufbx_matrix_for_normals(&node->geometry_to_world);
            for (uint32_t t = part.first; t < part.end; t++) {
                for (int v = 0; v < 3; v++) {
                    uint32_t ix = m->triangles[t].corners[v];
                    ufbx_vec3 pos = ufbx_get_vertex_vec3(&mesh->skinned_position, ix);
                    ufbx_vec3 n = ufbx_get_vertex_vec3(&mesh->skinned_normal, ix);
                    if (mesh->skinned_is_local) {
                        pos = ufbx_transform_position(&node->geometry_to_world, pos);
                        n = ufbx_transform_direction(&normal, n);
                    }
                    jfloat *dst = output + 18 * t + 6 * v;
                    put3(dst, pos);
                    put3(dst + 3, ufbx_vec3_normalize(n));
                }
            }
        }
        jfloat *dst = output + 18 * m->ntri;
        for (size_t i = 0; i < s->nodes.count; i++) {
            ufbx_node *node = s->nodes.data[i];
            if (!node->bone) continue;
            ufbx_node *parent = node->parent && node->parent->bone ? node->parent : node;
            put3(dst, parent->node_to_world.cols[3]);
            put3(dst + 3, node->node_to_world.cols[3]);
            dst += 6;
        }
        (*env)->ReleaseFloatArrayElements(env, buffer, output, 0);
    }
    if (s != m->scene) ufbx_free_scene(s);
}
