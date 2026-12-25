package com.bytelab.unitydiff.core;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/** Inspector wording for serialized names, and the engine enums that are stored as numbers. */
public final class Names {
    private Names() {}

    /** Classes that hold scene-wide settings rather than belonging to an object. */
    public static final Set<Integer> SCENE_SETTINGS = Set.of(29, 104, 157, 196, 850595691);
    public static final int SCENE_ROOTS = 1660057539;

    private static final Map<String, String> LABELS = new HashMap<>();
    private static final Map<String, String[]> ENUMS = new HashMap<>();

    static {
        String[] l = {
                "m_IsActive", "Active", "m_LocalPosition", "Position", "m_LocalRotation", "Rotation",
                "m_LocalScale", "Scale", "m_LocalEulerAnglesHint", "Rotation Hint", "m_TagString", "Tag",
                "m_StaticEditorFlags", "Static Flags", "m_SourcePrefab", "Prefab", "m_Father", "Parent",
                "m_TransformParent", "Parent", "m_Script", "Script", "m_LODs", "LODs",
                "m_CullTransformedAABB", "Cull Transformed AABB", "m_FogMode", "Fog Mode", "m_Fog", "Fog",
                "m_LinearFogStart", "Fog Start", "m_LinearFogEnd", "Fog End", "looping", "Looping",
                "m_AnchoredPosition", "Anchored Position", "m_SizeDelta", "Size Delta",
                "ShapeModule", "Shape", "EmissionModule", "Emission", "InitialModule", "Main",
                "SizeModule", "Size over Lifetime", "RotationModule", "Rotation over Lifetime",
                "ColorModule", "Color over Lifetime", "VelocityModule", "Velocity over Lifetime",
                "NoiseModule", "Noise", "TrailModule", "Trails", "LightsModule", "Lights",
                "CollisionModule", "Collision", "TriggerModule", "Triggers", "SubModule", "Sub Emitters",
                "UVModule", "Texture Sheet Animation", "ForceModule", "Force over Lifetime",
                "ExternalForcesModule", "External Forces", "ClampVelocityModule", "Limit Velocity over Lifetime",
                "InheritVelocityModule", "Inherit Velocity", "SizeBySpeedModule", "Size by Speed",
                "RotationBySpeedModule", "Rotation by Speed", "ColorBySpeedModule", "Color by Speed",
                "CustomDataModule", "Custom Data", "LifetimeByEmitterSpeedModule", "Lifetime by Emitter Speed"};
        for (int i = 0; i < l.length; i += 2) LABELS.put(l[i], l[i + 1]);
        ENUMS.put("108/m_Type", new String[]{"Spot", "Directional", "Point", "Area", "Disc"});
        ENUMS.put("108/m_Shadows/m_Type", new String[]{"No Shadows", "Hard Shadows", "Soft Shadows"});
        ENUMS.put("104/m_FogMode", new String[]{"None", "Linear", "Exponential", "Exponential Squared"});
        ENUMS.put("104/m_AmbientMode", new String[]{"Skybox", "Gradient", null, "Color", "Custom"});
        for (String c : new String[]{"23", "137", "199", "96", "120"}) {
            ENUMS.put(c + "/m_CastShadows", new String[]{"Off", "On", "Two Sided", "Shadows Only"});
            ENUMS.put(c + "/m_LightProbeUsage", new String[]{"Off", "Blend Probes", "Use Proxy Volume", null, "Custom Provided"});
            ENUMS.put(c + "/m_ReflectionProbeUsage", new String[]{"Off", "Blend Probes", "Blend Probes And Skybox", "Simple"});
            ENUMS.put(c + "/m_ReceiveGI", new String[]{null, "Lightmaps", "Light Probes"});
        }
        ENUMS.put("198/ShapeModule/type", new String[]{"Sphere", "Sphere Shell", "Hemisphere", "Hemisphere Shell", "Cone", "Box",
                "Mesh", "Cone Shell", "Cone Volume", "Cone Volume Shell", "Circle", "Circle Edge", "Edge", "Mesh Renderer",
                "Skinned Mesh Renderer", "Box Shell", "Box Edge", "Donut", "Rectangle", "Sprite", "Sprite Renderer"});
        ENUMS.put("199/m_RenderMode", new String[]{"Billboard", "Stretched Billboard", "Horizontal Billboard", "Vertical Billboard", "Mesh", "None"});
    }

    private static final Map<Integer, String> CLASSES = new HashMap<>();

    static {
        Object[] c = {1, "GameObject", 4, "Transform", 20, "Camera", 21, "Material", 23, "MeshRenderer", 28, "Texture2D",
                33, "MeshFilter", 43, "Mesh", 54, "Rigidbody", 64, "MeshCollider", 65, "BoxCollider", 81, "AudioListener",
                82, "AudioSource", 95, "Animator", 96, "TrailRenderer", 104, "RenderSettings", 108, "Light", 111, "Animation",
                114, "MonoBehaviour", 120, "LineRenderer", 135, "SphereCollider", 136, "CapsuleCollider",
                137, "SkinnedMeshRenderer", 157, "LightmapSettings", 195, "NavMeshAgent", 196, "NavMeshSettings",
                198, "ParticleSystem", 199, "ParticleSystemRenderer", 205, "LODGroup", 212, "SpriteRenderer",
                222, "CanvasRenderer", 223, "Canvas", 224, "RectTransform", 225, "CanvasGroup", 1001, "PrefabInstance"};
        for (int i = 0; i < c.length; i += 2) CLASSES.put((Integer) c[i], (String) c[i + 1]);
    }

    static String className(int id) {
        return CLASSES.getOrDefault(id, "Class " + id);
    }

    /** The name of a stored enum number, or null. {@code path} uses '/' and no list indexes. */
    static String enumName(int classId, String path, String value) {
        String[] e = ENUMS.get(classId + "/" + path);
        Double d = e == null ? null : Num.parse(value);
        if (d == null || d < 0 || d >= e.length) return null;
        return e[d.intValue()];
    }

    /** The component a property belongs to, for overrides whose target sits inside a model file. */
    static int guessClass(String property) {
        String p = property.contains(".") ? property.substring(0, property.indexOf('.')) : property;
        return switch (p) {
            case "m_LocalPosition", "m_LocalRotation", "m_LocalScale", "m_LocalEulerAnglesHint", "m_RootOrder", "m_ConstrainProportionsScale" -> 4;
            case "m_IsActive", "m_Name", "m_Layer", "m_TagString", "m_StaticEditorFlags" -> 1;
            case "m_LODs", "m_Size", "m_LocalReferencePoint", "m_FadeMode", "m_AnimateCrossFading", "m_LastLODIsBillboard" -> 205;
            case "m_Materials", "m_CastShadows", "m_ReceiveShadows", "m_ScaleInLightmap", "m_ReceiveGI", "m_LightProbeUsage",
                 "m_ReflectionProbeUsage", "m_RenderingLayerMask", "m_StitchLightmapSeams", "m_LightmapParameters",
                 "m_StaticShadowCaster", "m_MotionVectors", "m_DynamicOccludee" -> 23;
            case "m_Mesh" -> 33;
            case "m_Controller", "m_Avatar", "m_ApplyRootMotion", "m_CullingMode", "m_UpdateMode" -> 95;
            default -> 0;
        };
    }

    /** Label of a '/'-separated property path, e.g. {@code Shadows / Strength} or {@code Materials / Element 0}. */
    public static String label(String path) {
        // Particle settings wrap their number in a small group the Inspector does not show.
        if (path.endsWith("/scalar") || path.endsWith("/value") && path.startsWith("ShapeModule/")) path = path.substring(0, path.lastIndexOf('/'));
        StringBuilder sb = new StringBuilder();
        for (String s : path.split("/")) {
            if (sb.length() > 0) sb.append(" / ");
            if (s.startsWith("[") && s.endsWith("]")) sb.append("Element ").append(s, 1, s.length() - 1);
            else sb.append(LABELS.getOrDefault(s, nicify(s)));
        }
        return sb.toString();
    }

    /** Same rules as Unity's ObjectNames.NicifyVariableName. */
    static String nicify(String s) {
        if (s.startsWith("<")) {
            int e = s.indexOf(">k__BackingField");
            if (e > 0) s = s.substring(1, e);
        }
        // Shader properties and dictionary keys are shown as they are written.
        if (s.startsWith("_") && s.length() > 1 && Character.isUpperCase(s.charAt(1)) || s.isEmpty() || s.indexOf(' ') >= 0) return s;
        int i = s.startsWith("m_") ? 2 : 0;
        while (i < s.length() - 1 && s.charAt(i) == '_') i++;
        if (i == 0 && s.length() > 1 && s.charAt(0) == 'k' && Character.isUpperCase(s.charAt(1))) i = 1;
        StringBuilder sb = new StringBuilder();
        for (int j = i; j < s.length(); j++) {
            char c = s.charAt(j);
            if (j == i) {
                sb.append(Character.toUpperCase(c));
                continue;
            }
            char p = s.charAt(j - 1);
            boolean next = j + 1 < s.length() && Character.isLowerCase(s.charAt(j + 1));
            if (Character.isUpperCase(c) && (!Character.isUpperCase(p) || next) && p != '_' || Character.isDigit(c) && Character.isLowerCase(p)) sb.append(' ');
            sb.append(c == '_' ? ' ' : c);
        }
        return sb.toString();
    }
}
