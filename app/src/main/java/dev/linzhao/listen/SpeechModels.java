package dev.linzhao.listen;

import android.content.res.AssetManager;
import com.k2fsa.sherpa.onnx.EndpointRule;
import com.k2fsa.sherpa.onnx.OfflineTts;
import com.k2fsa.sherpa.onnx.OfflineTtsConfig;
import com.k2fsa.sherpa.onnx.OnlineRecognizer;
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig;

final class SpeechModels {
    static OnlineRecognizer recognizer(AssetManager assets) {
        OnlineRecognizerConfig config = new OnlineRecognizerConfig();
        config.getFeatConfig().setSampleRate(16000);
        config.getFeatConfig().setFeatureDim(80);
        config.getModelConfig().getTransducer().setEncoder("models/asr/encoder.int8.onnx");
        config.getModelConfig().getTransducer().setDecoder("models/asr/decoder.onnx");
        config.getModelConfig().getTransducer().setJoiner("models/asr/joiner.int8.onnx");
        config.getModelConfig().setTokens("models/asr/tokens.txt");
        config.getModelConfig().setNumThreads(2);
        config.getModelConfig().setModelType("zipformer2");
        config.getEndpointConfig().setRule1(new EndpointRule(false, 2.4f, 0));
        config.getEndpointConfig().setRule2(new EndpointRule(true, 0.65f, 0));
        config.getEndpointConfig().setRule3(new EndpointRule(false, 0, 8));
        return new OnlineRecognizer(assets, config);
    }

    static OfflineTts synthesizer(AssetManager assets) {
        OfflineTtsConfig config = new OfflineTtsConfig();
        config.getModel().getVits().setModel("models/tts/model.onnx");
        config.getModel().getVits().setLexicon("models/tts/lexicon.txt");
        config.getModel().getVits().setTokens("models/tts/tokens.txt");
        config.getModel().setNumThreads(2);
        config.setRuleFsts("models/tts/phone.fst,models/tts/date.fst,models/tts/number.fst");
        return new OfflineTts(assets, config);
    }
}
