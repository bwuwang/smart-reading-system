import torch
from torch.utils.data import Dataset


class CMRCSlidingDataset(Dataset):
    def __init__(self, hf_dataset, tokenizer, max_length=384, stride=128):
        """
        hf_dataset: load_dataset("cmrc2018")["train"] 或 ["validation"]
        """
        self.dataset = hf_dataset
        self.tokenizer = tokenizer
        self.max_length = max_length
        self.stride = stride

        self.features = []
        self._prepare_features()

    def _prepare_features(self):

        for example_id, item in enumerate(self.dataset):

            context = item["context"]
            question = item["question"]

            answer_text = item["answers"]["text"][0]
            start_char = item["answers"]["answer_start"][0]
            end_char = start_char + len(answer_text)

            tokenized = self.tokenizer(
                question,
                context,
                max_length=self.max_length,
                truncation="only_second",
                stride=self.stride,
                return_overflowing_tokens=True,
                return_offsets_mapping=True,
                padding="max_length"
            )

            for i in range(len(tokenized["input_ids"])):

                input_ids = tokenized["input_ids"][i]
                attention_mask = tokenized["attention_mask"][i]
                offsets = tokenized["offset_mapping"][i]
                cls_index = input_ids.index(self.tokenizer.cls_token_id)
                sequence_ids = tokenized.sequence_ids(i)
                # 只保留 context 的 offsets，其它位置设为 None
                cleaned_offsets = []
                for k, offset in enumerate(offsets):
                    if sequence_ids[k] == 1:
                        cleaned_offsets.append(offset)
                    else:
                        cleaned_offsets.append(None)

                # 找 context token 范围
                context_start = None
                context_end = None

                for idx, seq_id in enumerate(sequence_ids):
                    if seq_id == 1 and context_start is None:
                        context_start = idx
                    if seq_id == 1:
                        context_end = idx

                start_position = cls_index
                end_position = cls_index

                # 如果答案在当前窗口内
                if context_start is not None and context_end is not None:

                    if (
                        offsets[context_start][0] <= start_char and
                        offsets[context_end][1] >= end_char
                    ):

                        # 找 start token
                        for idx in range(context_start, context_end + 1):
                            if offsets[idx][0] <= start_char < offsets[idx][1]:
                                start_position = idx
                                break

                        # 找 end token
                        for idx in range(context_start, context_end + 1):
                            if offsets[idx][0] < end_char <= offsets[idx][1]:
                                end_position = idx
                                break

                self.features.append({
                    "input_ids": torch.tensor(input_ids),
                    "attention_mask": torch.tensor(attention_mask),
                    "start_positions": torch.tensor(start_position),
                    "end_positions": torch.tensor(end_position),
                    # 下面这些用于评估阶段
                    "offset_mapping": cleaned_offsets,
                    "context": context,
                    "answer_text": answer_text,
                    "example_id": example_id
                })

    def __len__(self):
        return len(self.features)

    def __getitem__(self, idx):
        return {
            "input_ids": self.features[idx]["input_ids"],
            "attention_mask": self.features[idx]["attention_mask"],
            "start_positions": self.features[idx]["start_positions"],
            "end_positions": self.features[idx]["end_positions"]
        }