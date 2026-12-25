"""Génère les deux modèles ONNX livrés (pip install onnx). Aucun poids appris, aucune donnée tierce."""
import os, numpy as np, onnx
from onnx import TensorProto as T, helper as h, numpy_helper as nh
out = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "assets", "models"); os.makedirs(out, exist_ok=True)
def save(name, nodes, weights):
    io = [h.make_tensor_value_info(n, T.FLOAT, [1, 3, "h", "w"]) for n in ("image", "sortie")]
    m = h.make_model(h.make_graph(nodes, name, io[:1], io[1:], [nh.from_array(v.astype(np.float32), k) for k, v in weights.items()]), opset_imports=[h.make_opsetid("", 17)], producer_name="nvidia-bridge"); m.ir_version = 8
    onnx.save(m, os.path.join(out, name + ".onnx"))
# Netteté : x + 0,6 * (x - flou gaussien 3x3), bornée à [0, 1].
g = np.outer([1, 2, 1], [1, 2, 1]) / 16; k = -0.6 * g; k[1, 1] += 1.6
save("nettete", [h.make_node("Pad", ["image", "pads"], ["p"], mode="edge"), h.make_node("Conv", ["p", "k"], ["c"], group=3), h.make_node("Clip", ["c", "zero", "un"], ["sortie"])], {"k": np.stack([k[None]] * 3), "zero": np.array(0.), "un": np.array(1.)})
m = onnx.load(os.path.join(out, "nettete.onnx")); m.graph.initializer.append(nh.from_array(np.array([0, 0, 1, 1, 0, 0, 1, 1], np.int64), "pads")); onnx.checker.check_model(m); onnx.save(m, os.path.join(out, "nettete.onnx"))
# Charge : 3 -> 32, 6 couches 32 -> 32, 32 -> 3 (poids finaux nuls) ajoutée à l'image : la sortie est l'image d'entrée.
r = np.random.default_rng(1); C = 32; n = []; w = {}; cur = "image"
for i in range(8):
    a, b = (3 if i == 0 else C), (3 if i == 7 else C); w[f"k{i}"] = r.normal(0, .02, (b, a, 3, 3)) if i < 7 else np.zeros((b, a, 3, 3))
    n.append(h.make_node("Conv", [cur, f"k{i}"], [f"c{i}"], pads=[1] * 4)); cur = f"c{i}"
    if i < 7: n.append(h.make_node("Relu", [cur], [f"r{i}"])); cur = f"r{i}"
n.append(h.make_node("Add", ["image", cur], ["sortie"])); save("charge", n, w)
