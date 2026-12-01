"""A static Q/DQ Add with known output. A smoke test, not a speed benchmark."""
from pathlib import Path
import sys
import numpy as np
import onnx
from onnx import helper as h, numpy_helper as n, TensorProto as T

nodes = [h.make_node('QuantizeLinear', ['x','scale','zero'], ['xq']),
         h.make_node('DequantizeLinear', ['xq','scale','zero'], ['xd']),
         h.make_node('DequantizeLinear', ['constant','scale','zero'], ['c']),
         h.make_node('Add', ['xd','c'], ['sum']),
         h.make_node('QuantizeLinear', ['sum','scale','zero'], ['yq']),
         h.make_node('DequantizeLinear', ['yq','scale','zero'], ['y'])]
initializers=[n.from_array(np.array(.1,dtype=np.float32),'scale'),
              n.from_array(np.array(0,dtype=np.uint8),'zero'),
              n.from_array(np.full((1,1,16,16),30,dtype=np.uint8),'constant')]
graph=h.make_graph(nodes,'qnn-smoke',[h.make_tensor_value_info('x',T.FLOAT,[1,1,16,16])],
                   [h.make_tensor_value_info('y',T.FLOAT,[1,1,16,16])],initializers)
model=h.make_model(graph,opset_imports=[h.make_opsetid('',18)],ir_version=9)
onnx.checker.check_model(model)
onnx.save(model,sys.argv[1])
if len(sys.argv)>2 and sys.argv[2]=='uint8':
    del model.graph.node[-1]
    del model.graph.node[0]
    model.graph.input[0].name='xq'
    model.graph.input[0].type.tensor_type.elem_type=T.UINT8
    model.graph.output[0].name='yq'
    model.graph.output[0].type.tensor_type.elem_type=T.UINT8
    onnx.checker.check_model(model)
    onnx.save(model,sys.argv[1])
