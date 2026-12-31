# MALIX PS3 — Editor de controlos

`control-editor-concept.png` é a referência visual da proposta neon azul.

A tela Android funcional está implementada em `ControlEditorActivity.kt` e usa
`TouchPadView` para selecionar e arrastar os controlos. O tamanho individual e a
opacidade são guardados nas preferências Android. A edição permanece na camada
Android; não altera o núcleo Rust nem a ponte JNI.

A proposta visual é uma referência de design, não uma captura da aplicação em execução.
